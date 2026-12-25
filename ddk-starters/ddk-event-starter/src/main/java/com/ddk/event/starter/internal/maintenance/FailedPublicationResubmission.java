package com.ddk.event.starter.internal.maintenance;

import com.ddk.event.starter.config.DdkEventProperties;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 每轮重投至多一批失败的发布，跳过已经到重投上限的。
 * <p>
 * Modulith 先按发布时间取出最早的若干条失败记录，再应用过滤条件。到上限的记录保持 FAILED，又总是最早的，
 * 攒够一批之后就会占满每一次读取，后面的发布再也轮不到。所以这里数出跳过了多少条，读满了却没凑够一批时，
 * 至少翻倍地多读，再来一次；跳过的数量留到下一轮，下一轮一次就能读够。
 */
final class FailedPublicationResubmission {

    private final FailedEventPublications publications;

    private final DdkEventProperties.Maintenance settings;

    /**
     * 上一轮跳过的发布数量，只有持有维护锁的线程读写；不准确只会多读一次，不影响结果。
     */
    private volatile int exhausted;

    FailedPublicationResubmission(FailedEventPublications publications, DdkEventProperties.Maintenance settings) {
        this.publications = publications;
        this.settings = settings;
    }

    /**
     * @return 重投了多少条
     */
    int run() {
        Batch batch = new Batch(settings.getResubmitBatchSize(), settings.getResubmitMaxAttempts());
        ResubmissionOptions options = ResubmissionOptions.defaults().withMinAge(settings.getResubmitMinAge()).withFilter(batch::take);
        if (settings.getResubmitMaxAttempts() <= 0) {
            publications.resubmit(options.withBatchSize(settings.getResubmitBatchSize()));
            return batch.size();
        }
        long wanted = (long) settings.getResubmitBatchSize() + exhausted;
        int window;
        do {
            window = (int) Math.min(Integer.MAX_VALUE, wanted);
            batch.startReading();
            publications.resubmit(options.withBatchSize(window));
            exhausted = batch.skipped;
            wanted = Math.max(2L * window, (long) settings.getResubmitBatchSize() + exhausted);
        } while (batch.seen == window && !batch.full());
        return batch.size();
    }

    /**
     * 正在凑的一批，以及最近一次读取里看过和跳过的数量。
     */
    private static final class Batch {

        private final int capacity;

        private final int maxAttempts;

        private final Set<UUID> taken = new HashSet<>();

        private int seen;

        private int skipped;

        private Batch(int capacity, int maxAttempts) {
            this.capacity = capacity;
            this.maxAttempts = maxAttempts;
        }

        private void startReading() {
            seen = 0;
            skipped = 0;
        }

        private boolean take(EventPublication publication) {
            seen++;
            boolean exhausted = maxAttempts > 0 && publication.getCompletionAttempts() >= maxAttempts;
            if (exhausted || taken.contains(publication.getIdentifier())) {
                skipped++;
                return false;
            }
            return !full() && taken.add(publication.getIdentifier());
        }

        private boolean full() {
            return taken.size() >= capacity;
        }

        private int size() {
            return taken.size();
        }
    }
}
