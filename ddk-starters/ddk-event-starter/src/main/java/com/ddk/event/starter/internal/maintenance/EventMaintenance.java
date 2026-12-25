package com.ddk.event.starter.internal.maintenance;

import com.ddk.core.internal.BackgroundTask;
import com.ddk.event.starter.config.DdkEventProperties;
import com.ddk.event.starter.inbox.IdempotentConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;

import java.util.List;
import java.util.stream.Collectors;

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

    private final @Nullable FailedPublicationResubmission resubmission;

    private final @Nullable CompletedEventPublications completed;

    private final @Nullable IdempotentConsumer inbox;

    private final DdkEventProperties.Maintenance settings;

    private final MaintenanceLock lock;

    /**
     * 没有配置陈旧时长的发布状态，见 {@link #start}。
     */
    private final List<String> unwatched;

    private final BackgroundTask task = new BackgroundTask("ddk-event-maintenance", this::runOnce,
            e -> log.error("Event maintenance round failed, will try again in the next round", e));

    public EventMaintenance(@Nullable FailedEventPublications failed, @Nullable CompletedEventPublications completed,
            @Nullable IdempotentConsumer inbox, DdkEventProperties.Maintenance settings, MaintenanceLock lock) {
        this(failed, completed, inbox, settings, lock, List.of());
    }

    /**
     * @param unwatched Spring Modulith 的陈旧检测没有覆盖的发布状态，例如 {@code published}
     */
    public EventMaintenance(@Nullable FailedEventPublications failed, @Nullable CompletedEventPublications completed,
            @Nullable IdempotentConsumer inbox, DdkEventProperties.Maintenance settings, MaintenanceLock lock, List<String> unwatched) {
        settings.validate();
        this.resubmission = failed != null && settings.isResubmitFailed() ? new FailedPublicationResubmission(failed, settings) : null;
        this.completed = completed;
        this.inbox = inbox;
        this.settings = settings;
        this.lock = lock;
        this.unwatched = List.copyOf(unwatched);
    }

    /**
     * 执行一轮维护，拿不到锁时跳过。
     */
    public void runOnce() {
        lock.run(this::maintain);
    }

    private void maintain() {
        if (resubmission != null) {
            step("resubmit failed publications", () -> reportBacklog(resubmission.run()));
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

    private void reportBacklog(int resubmitted) {
        if (resubmitted >= settings.getResubmitBatchSize()) {
            log.info("Resubmitted {} failed event publications, a full batch, so more are probably waiting for the next round in {}. "
                    + "Raise ddk.event.maintenance.resubmit-batch-size to work off a backlog faster", resubmitted, settings.getInterval());
        }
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
        if (resubmission != null && !unwatched.isEmpty()) {
            log.warn("ddk.event.maintenance resubmits publications that are FAILED. Those that were being delivered when an instance was killed "
                    + "stay in another state and are never delivered, because Spring Modulith does not check these states for stale publications: {}. "
                    + "Set {}, for example to 5m; it must be longer than a delivery takes, including the wait for a free thread",
                    String.join(", ", unwatched), unwatched.stream().map(state -> "spring.modulith.events.staleness." + state)
                            .collect(Collectors.joining(", ")));
        }
        task.start(settings.getInterval(), settings.getInterval());
    }

    @Override
    public void stop() {
        task.stop(false);
    }

    @Override
    public boolean isRunning() {
        return task.isRunning();
    }
}
