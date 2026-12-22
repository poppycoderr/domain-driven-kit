package com.ddk.concurrency.starter;

import com.ddk.concurrency.starter.config.DdkConcurrencyProperties.InsideTransaction;
import com.ddk.concurrency.starter.internal.RedisReplies;
import com.ddk.concurrency.starter.internal.TransactionState;
import com.ddk.core.domain.Identifier;
import com.ddk.core.exception.AggregateBusyException;
import org.jspecify.annotations.Nullable;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * 按聚合加锁执行一段逻辑，是 {@link AggregateLock} 的编程式入口。
 * <p>
 * 锁名是「前缀 + lock: + 聚合类型 + : + 聚合标识」，同一个线程可以重入。锁要覆盖事务的提交，所以要在事务之外调用它：
 * 在事务里面加的锁会在提交之前释放，默认情况下这样调用会直接抛出异常。
 */
public class AggregateLocks {

    private static final Logger log = LoggerFactory.getLogger(AggregateLocks.class);

    // Redisson 的约定：持有时间为 -1 时由看门狗续期
    private static final long WATCHDOG = -1;

    private final RedissonClient redisson;

    private final String keyPrefix;

    private final Duration defaultWaitTime;

    private final @Nullable Duration defaultLeaseTime;

    private final InsideTransaction insideTransaction;

    /**
     * 不检查是否在事务里面加锁，保持这个构造方法原有的行为。
     */
    public AggregateLocks(RedissonClient redisson, String keyPrefix, Duration defaultWaitTime, @Nullable Duration defaultLeaseTime) {
        this(redisson, keyPrefix, defaultWaitTime, defaultLeaseTime, InsideTransaction.IGNORE);
    }

    public AggregateLocks(RedissonClient redisson, String keyPrefix, Duration defaultWaitTime, @Nullable Duration defaultLeaseTime,
            InsideTransaction insideTransaction) {
        this.insideTransaction = insideTransaction;
        this.redisson = redisson;
        this.keyPrefix = keyPrefix;
        this.defaultWaitTime = defaultWaitTime;
        this.defaultLeaseTime = defaultLeaseTime;
    }

    /**
     * 用默认的等待与持有时间加锁执行。
     *
     * @throws AggregateBusyException 等待时间内没有拿到锁
     */
    public <T, E extends Throwable> T execute(String type, Object id, Action<T, E> action) throws E {
        return execute(type, id, defaultWaitTime, defaultLeaseTime, action);
    }

    /**
     * @param leaseTime 持有锁的最长时间；为 {@code null} 时由 Redisson 的看门狗自动续期，直到执行结束
     * @throws AggregateBusyException 等待时间内没有拿到锁
     * @throws CancellationException  调用时或等锁时线程被中断（例如应用关闭、任务被取消）；中断标志保留，操作没有执行
     * @throws IllegalStateException  当前已经在事务里，并且配置为不允许在事务里面加锁
     */
    public <T, E extends Throwable> T execute(String type, Object id, Duration waitTime, @Nullable Duration leaseTime, Action<T, E> action)
            throws E {
        String name = lockName(type, id);
        if (Thread.currentThread().isInterrupted()) {
            throw cancelled(name, null);
        }
        RLock lock = redisson.getLock(name);
        checkOutsideTransaction(lock, name);
        if (!acquire(lock, name, waitTime, leaseTime)) {
            throw new AggregateBusyException(type);
        }
        T result;
        try {
            result = action.run();
        } catch (Throwable failure) {
            release(lock, name, failure);
            throw failure;
        }
        release(lock, name, null);
        return result;
    }

    /**
     * 操作可能因为线程被中断而结束，中断标志还在：这时仍然要等到释放的结果，否则看门狗会一直为这把锁续期。
     * <p>
     * 释放失败不改变操作的结果：操作已经做完，事务可能已经提交，报成失败会让调用方重试一件做过的事，
     * {@code @Idempotent} 也会因此撤销登记。Redisson 不论释放成败都停止续期，锁在剩余的持有时间之后自己过期。
     */
    private static void release(RLock lock, String name, @Nullable Throwable failure) {
        try {
            RedisReplies.await(lock.unlockAsync(Thread.currentThread().threadId()));
        } catch (IllegalMonitorStateException e) {
            log.warn("Lock [{}] expired before the operation finished; raise the lease time or leave it to the watchdog", name);
        } catch (RuntimeException e) {
            log.warn("Could not release lock [{}]; it is no longer renewed and expires on its own", name, e);
            if (failure != null) {
                failure.addSuppressed(e);
            }
        }
    }

    /**
     * 同时独占同一类型的多个聚合，用默认的等待与持有时间。
     * <p>
     * 锁按名称排序后依次获取。所有调用方都按同一个顺序加锁，两个操作各持有一把、互相等对方那一把的死锁就不会出现；
     * 自己写嵌套的 {@code execute} 时顺序取决于调用方传入的顺序，做不到这一点。等待时间对每一把锁分别计算。
     *
     * @throws AggregateBusyException 其中任何一把锁在等待时间内没有拿到；已经拿到的会被释放
     */
    public <T, E extends Throwable> T executeAll(String type, Collection<?> ids, Action<T, E> action) throws E {
        List<Object> ordered = ids.stream().distinct().sorted(Comparator.comparing(id -> lockName(type, id))).map(id -> (Object) id).toList();
        return executeNested(type, ordered, 0, action);
    }

    private <T, E extends Throwable> T executeNested(String type, List<Object> ids, int index, Action<T, E> action) throws E {
        if (index == ids.size()) {
            return action.run();
        }
        return execute(type, ids.get(index), () -> executeNested(type, ids, index + 1, action));
    }

    /**
     * 重入已经持有的锁不算：那把锁是在事务之外拿到的，会一直持有到最外层结束。
     */
    private void checkOutsideTransaction(RLock lock, String name) {
        if (insideTransaction == InsideTransaction.IGNORE || !TransactionState.active() || lock.isHeldByCurrentThread()) {
            return;
        }
        String message = "Lock [" + name + "] is being acquired inside a transaction and would be released before the commit: "
                + "acquire the lock first and start the transaction inside it";
        if (insideTransaction == InsideTransaction.FAIL) {
            throw new IllegalStateException(message + ". Set ddk.concurrency.lock.inside-transaction=warn to log instead");
        }
        log.warn(message);
    }

    public String lockName(String type, Object id) {
        Object raw = id instanceof Identifier<?> identifier ? identifier.value() : id;
        return keyPrefix + "lock:" + type + ":" + raw;
    }

    /**
     * 中断不算锁被占用：被取消的操作不能报成「资源繁忙」，否则调用方会把它当成可以重试的冲突。
     * <p>
     * 用异步接口加锁，是为了在中断之后仍然知道结果：命令可能已经发出，Redis 随后授予的锁没有人释放，看门狗会一直续期。
     * 这次加锁不取消，拿到之后立即释放；取消它的话，它可能吞掉一条释放通知，让本进程里其他等锁的线程多等。
     */
    private static boolean acquire(RLock lock, String name, Duration waitTime, @Nullable Duration leaseTime) {
        long threadId = Thread.currentThread().threadId();
        CompletableFuture<Boolean> attempt = lock.tryLockAsync(waitTime.toMillis(), leaseTime == null ? WATCHDOG : leaseTime.toMillis(),
                TimeUnit.MILLISECONDS, threadId).toCompletableFuture();
        try {
            return attempt.get();
        } catch (InterruptedException e) {
            attempt.thenAccept(acquired -> {
                if (acquired) {
                    lock.unlockAsync(threadId);
                }
            });
            Thread.currentThread().interrupt();
            throw cancelled(name, e);
        } catch (CancellationException e) {
            // 没有人取消这次加锁：等待时间在订阅释放通知的途中用完时，Redisson 会这样结束它
            return false;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (ranOutOfTimeSubscribing(cause)) {
                return false;
            }
            throw RedisReplies.failure(cause);
        }
    }

    /**
     * 等待时间在订阅释放通知的途中用完：锁被别人持有，算资源繁忙。Redisson 的同步加锁也这样处理。
     */
    private static boolean ranOutOfTimeSubscribing(Throwable failure) {
        return failure instanceof RedisTimeoutException && failure.getMessage() != null
                && failure.getMessage().startsWith("Unable to acquire subscription lock");
    }

    private static CancellationException cancelled(String name, @Nullable InterruptedException cause) {
        CancellationException cancelled = new CancellationException("Interrupted while waiting for lock [" + name + "]");
        if (cause != null) {
            cancelled.initCause(cause);
        }
        return cancelled;
    }

    /**
     * 持锁期间执行的逻辑。
     */
    @FunctionalInterface
    public interface Action<T, E extends Throwable> {

        T run() throws E;
    }
}
