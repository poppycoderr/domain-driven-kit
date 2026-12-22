package com.ddk.concurrency.starter;

import com.ddk.core.exception.AggregateBusyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.RedisResponseTimeoutException;
import org.redisson.client.RedisTimeoutException;
import org.redisson.misc.CompletableFutureWrapper;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 真实 Redis 上难以稳定构造的时序：加锁命令的结果由测试决定何时返回。
 */
class AggregateLocksTest {

    private final RLock lock = mock(RLock.class);

    private final CompletableFuture<Boolean> attempt = new CompletableFuture<>();

    private AggregateLocks locks;

    @BeforeEach
    void setUp() {
        RedissonClient redisson = mock(RedissonClient.class);
        when(redisson.getLock("ddk:lock:order:1")).thenReturn(lock);
        when(lock.tryLockAsync(anyLong(), anyLong(), any(TimeUnit.class), anyLong())).thenReturn(new CompletableFutureWrapper<>(attempt));
        when(lock.unlockAsync(anyLong())).thenReturn(new CompletableFutureWrapper<>((Void) null));
        locks = new AggregateLocks(redisson, "ddk:", Duration.ofSeconds(3), null);
    }

    @Test
    @DisplayName("中断之后加锁命令才返回成功：以加锁的那个线程的身份释放一次")
    void releasesALockThatArrivesAfterTheInterruption() throws Exception {
        CompletableFuture<Throwable> failure = new CompletableFuture<>();
        AtomicLong callerId = new AtomicLong();
        Thread caller = new Thread(() -> {
            callerId.set(Thread.currentThread().threadId());
            try {
                locks.execute("order", 1L, () -> null);
                failure.complete(null);
            } catch (Throwable e) {
                failure.complete(e);
            }
        });
        caller.start();
        verify(lock, timeout(5000)).tryLockAsync(anyLong(), anyLong(), any(TimeUnit.class), anyLong());
        caller.interrupt();

        assertThat(failure.get(5, TimeUnit.SECONDS)).isInstanceOf(CancellationException.class);
        verify(lock, never()).unlockAsync(anyLong());
        attempt.complete(true);
        verify(lock).unlockAsync(callerId.get());
    }

    @Test
    @DisplayName("调用时线程已被中断：不向 Redis 发加锁命令")
    void doesNotAcquireWhenAlreadyInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> locks.execute("order", 1L, () -> null)).isInstanceOf(CancellationException.class);
        } finally {
            assertThat(Thread.interrupted()).as("the flag is kept").isTrue();
        }
        verify(lock, never()).tryLockAsync(anyLong(), anyLong(), any(TimeUnit.class), anyLong());
    }

    @Test
    @DisplayName("操作结束时锁已经过期：结果照常返回，只记警告")
    void anExpiredLockDoesNotFailTheOperation() {
        attempt.complete(true);
        when(lock.unlockAsync(anyLong())).thenReturn(new CompletableFutureWrapper<>(new IllegalMonitorStateException("not locked by current thread")));

        assertThat(locks.<String, RuntimeException>execute("order", 1L, () -> "done")).isEqualTo("done");
    }

    @Test
    @DisplayName("释放锁时 Redis 没有回应：成功的操作照常返回结果，失败的操作仍抛出自己的异常，释放的异常附在它上面")
    void aFailedReleaseDoesNotChangeTheOutcome() {
        attempt.complete(true);
        RedisException down = new RedisResponseTimeoutException("Redis server response timeout");
        when(lock.unlockAsync(anyLong())).thenReturn(new CompletableFutureWrapper<>(down));

        assertThat(locks.<String, RuntimeException>execute("order", 1L, () -> "done")).isEqualTo("done");
        assertThatThrownBy(() -> locks.execute("order", 1L, () -> {
            throw new IllegalStateException("order already shipped");
        })).hasMessage("order already shipped").satisfies(failure -> assertThat(failure.getSuppressed()).containsExactly(down));
    }

    @Test
    @DisplayName("等待时间在订阅锁的释放通知时用完，算资源繁忙；Redis 没有回应仍按故障抛出")
    void tellsWaitingTooLongFromAFailure() {
        attempt.completeExceptionally(new RedisTimeoutException("Unable to acquire subscription lock after 3000ms. "));
        assertThatThrownBy(() -> locks.execute("order", 1L, () -> null)).isInstanceOf(AggregateBusyException.class);

        CompletableFuture<Boolean> cancelled = new CompletableFuture<>();
        cancelled.completeExceptionally(new CancellationException());
        when(lock.tryLockAsync(anyLong(), anyLong(), any(TimeUnit.class), anyLong())).thenReturn(new CompletableFutureWrapper<>(cancelled));
        assertThatThrownBy(() -> locks.execute("order", 1L, () -> null)).isInstanceOf(AggregateBusyException.class);

        RedisException down = new RedisResponseTimeoutException("Redis server response timeout");
        when(lock.tryLockAsync(anyLong(), anyLong(), any(TimeUnit.class), anyLong())).thenReturn(new CompletableFutureWrapper<>(down));
        assertThatThrownBy(() -> locks.execute("order", 1L, () -> null)).isSameAs(down);
    }
}
