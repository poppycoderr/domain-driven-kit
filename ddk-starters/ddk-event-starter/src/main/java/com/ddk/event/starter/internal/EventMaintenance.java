package com.ddk.event.starter.internal;

import com.ddk.event.starter.config.DdkEventProperties;
import com.ddk.event.starter.inbox.IdempotentConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 定时维护事件的持久化记录，全部通过 Spring Modulith 和 {@link IdempotentConsumer} 的公开接口完成，不直接改表：
 * <ol>
 *     <li>重投失败的发布：Modulith 把投递失败、以及陈旧检测判定卡住的发布标记为 FAILED，这里按批重投；</li>
 *     <li>删除超过保留期的已完成发布；</li>
 *     <li>删除超过保留期的已处理消息记录。</li>
 * </ol>
 * 每一步单独捕获异常，一步失败不影响其他步骤和下一轮。Modulith 默认的 JDBC 结构用条件更新认领每一条重投，旧结构
 * （{@code spring.modulith.events.jdbc.use-legacy-structure=true}）不认领；有 {@link MaintenanceLock} 时整轮在锁里执行，
 * 两种结构下都只有一个实例在维护。
 */
public class EventMaintenance implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(EventMaintenance.class);

    private final @Nullable FailedEventPublications failed;

    private final @Nullable CompletedEventPublications completed;

    private final @Nullable IdempotentConsumer inbox;

    private final DdkEventProperties.Maintenance settings;

    private final MaintenanceLock lock;

    /**
     * 上一轮跳过的发布数量，只有持有维护锁的线程读写；不准确只会多读一次，不影响结果。
     */
    private volatile int exhausted;

    private @Nullable ScheduledExecutorService executor;

    public EventMaintenance(@Nullable FailedEventPublications failed, @Nullable CompletedEventPublications completed,
            @Nullable IdempotentConsumer inbox, DdkEventProperties.Maintenance settings, MaintenanceLock lock) {
        settings.validate();
        this.failed = failed;
        this.completed = completed;
        this.inbox = inbox;
        this.settings = settings;
        this.lock = lock;
    }

    /**
     * 执行一轮维护，拿不到锁时跳过。
     */
    public void runOnce() {
        lock.run(this::maintain);
    }

    private void maintain() {
        if (settings.isResubmitFailed() && failed != null) {
            step("resubmit failed publications", () -> resubmit(failed));
        }
        if (settings.getDeleteCompletedAfter().isPositive() && completed != null) {
            step("delete completed publications", () -> completed.deletePublicationsOlderThan(settings.getDeleteCompletedAfter()));
        }
        if (settings.getInboxRetention().isPositive() && inbox != null) {
            step("purge processed messages", () -> {
                int purged = inbox.purgeOlderThan(settings.getInboxRetention(), settings.getInboxPurgeBatchSize());
                if (purged > 0) {
                    log.debug("Purged {} processed message records older than {}", purged, settings.getInboxRetention());
                }
            });
        }
    }

    /**
     * 重投至多一批失败的发布，跳过已经到重投上限的。
     * <p>
     * Modulith 先按发布时间取出最早的 {@code batchSize} 条失败记录，再应用过滤条件。到上限的记录保持 FAILED，又总是最早的，
     * 攒够一批之后就会占满每一次读取，后面的发布再也轮不到。所以这里数出跳过了多少条，读满了却没凑够一批时，
     * 至少翻倍地多读，再来一次；跳过的数量留到下一轮，下一轮一次就能读够。
     */
    private void resubmit(FailedEventPublications publications) {
        ResubmissionOptions options = ResubmissionOptions.defaults().withMinAge(settings.getResubmitMinAge());
        int batchSize = settings.getResubmitBatchSize();
        int maxAttempts = settings.getResubmitMaxAttempts();
        if (maxAttempts <= 0) {
            publications.resubmit(options.withBatchSize(batchSize));
            return;
        }
        Set<UUID> resubmitted = new HashSet<>();
        long wanted = (long) batchSize + exhausted;
        int window;
        int read;
        do {
            window = (int) Math.min(Integer.MAX_VALUE, wanted);
            AtomicInteger seen = new AtomicInteger();
            AtomicInteger skipped = new AtomicInteger();
            publications.resubmit(options.withBatchSize(window).withFilter(publication -> {
                seen.incrementAndGet();
                if (publication.getCompletionAttempts() >= maxAttempts || resubmitted.contains(publication.getIdentifier())) {
                    skipped.incrementAndGet();
                    return false;
                }
                return resubmitted.size() < batchSize && resubmitted.add(publication.getIdentifier());
            }));
            read = seen.get();
            exhausted = skipped.get();
            wanted = Math.max(2L * window, (long) batchSize + exhausted);
        } while (read == window && resubmitted.size() < batchSize);
    }

    private static void step(String name, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("Event maintenance could not {}, will try again in the next round", name, e);
        }
    }

    @Override
    public void start() {
        if (!lock.distributed()) {
            log.warn("ddk.event.maintenance runs on every instance because no ShedLock LockProvider is available: failed publications may be "
                    + "resubmitted by several instances at once, and consumers see duplicates. Add ddk-job-starter or a LockProvider bean, "
                    + "or enable maintenance on one instance only");
        }
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ddk-event-maintenance");
            thread.setDaemon(true);
            return thread;
        });
        long interval = settings.getInterval().toMillis();
        scheduler.scheduleWithFixedDelay(this::runSafely, interval, interval, TimeUnit.MILLISECONDS);
        executor = scheduler;
    }

    private void runSafely() {
        try {
            runOnce();
        } catch (Throwable e) {
            // 定时任务抛出任何异常后就不再被调度，Error 也不例外
            log.error("Event maintenance round failed, will try again in the next round", e);
        }
    }

    @Override
    public void stop() {
        ScheduledExecutorService scheduler = executor;
        if (scheduler != null) {
            scheduler.shutdown();
            executor = null;
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }
}
