package com.ddk.event.starter.internal.rocketmq;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.common.message.MessageExt;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 正在失败的队列：每个消费组的每个队列连续失败了几次。成功一次就清掉。
 * <p>
 * 队列在重平衡时会转给别的实例，本实例再也收不到它的消息，也就等不到那次清零的成功。所以失败记录有时效：顺序消费默认每秒重试一次，
 * 超过 {@link #STALE_AFTER} 没有再失败的队列不再计入，否则这个数会停在最后的值上，直到重启。
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class QueueFailures {

    static final Duration STALE_AFTER = Duration.ofMinutes(5);

    private final Map<String, Map<String, Failure>> groups = new ConcurrentHashMap<>();

    private final Clock clock;

    void failed(String group, MessageExt message, int attempt) {
        groups.computeIfAbsent(group, ignored -> new ConcurrentHashMap<>()).put(queueOf(message), new Failure(attempt, clock.instant()));
    }

    void recovered(String group, MessageExt message) {
        Map<String, Failure> queues = groups.get(group);
        if (queues != null) {
            queues.remove(queueOf(message));
        }
    }

    /**
     * 一个消费组里连续失败最多的队列失败了几次；没有正在失败的队列时为 0。过了时效的记录顺便清掉。
     */
    int longest(String group) {
        Map<String, Failure> queues = groups.get(group);
        if (queues == null) {
            return 0;
        }
        Instant staleBefore = clock.instant().minus(STALE_AFTER);
        queues.values().removeIf(failure -> failure.at().isBefore(staleBefore));
        return queues.values().stream().mapToInt(Failure::count).max().orElse(0);
    }

    private static String queueOf(MessageExt message) {
        return message.getTopic() + "@" + message.getBrokerName() + "#" + message.getQueueId();
    }

    private record Failure(
            int count,

            Instant at
    ) {
    }
}
