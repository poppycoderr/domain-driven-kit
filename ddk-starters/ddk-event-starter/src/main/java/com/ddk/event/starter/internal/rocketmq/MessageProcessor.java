package com.ddk.event.starter.internal.rocketmq;

import com.ddk.event.starter.consumer.IntegrationEventDispatcher;
import com.ddk.event.starter.consumer.UndeliverableEvent;
import com.ddk.event.starter.consumer.UndeliverableEventHandler;
import org.apache.rocketmq.common.message.MessageExt;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 处理一个消费组收到的消息，决定它算消费完成还是要重试。
 * <p>
 * 顺序消费时，一条每次都失败的消息会让它所在的队列一直等待，RocketMQ 客户端对顺序消费的重试没有上限。
 * 连续失败记在 {@link QueueFailures} 里，达到 {@value #STUCK_AFTER} 次时记一条 ERROR。
 * <p>
 * 设置了失败上限时，一条消息失败到第 max-attempts 次就交给应用的 {@link UndeliverableEventHandler}：它正常返回，这条消息算消费完成，
 * 队列继续往下走；它抛出异常，这条消息照常失败。交出去之前的那一次让组里每个消费方都执行一遍，一个消费方失败不会让其他的漏掉这条消息。
 */
final class MessageProcessor {

    static final int STUCK_AFTER = 10;

    private static final Logger log = LoggerFactory.getLogger(MessageProcessor.class);

    private final IntegrationEventDispatcher dispatcher;

    private final boolean orderly;

    private final int maxAttempts;

    private final @Nullable UndeliverableEventHandler undeliverable;

    private final QueueFailures failures;

    MessageProcessor(IntegrationEventDispatcher dispatcher, boolean orderly, int maxAttempts, @Nullable UndeliverableEventHandler undeliverable,
            QueueFailures failures) {
        if (maxAttempts < 0) {
            throw new IllegalStateException("ddk.event.rocketmq.consumer.max-attempts must be 0 (no limit) or positive");
        }
        if (maxAttempts > 0 && undeliverable == null) {
            throw new IllegalStateException("ddk.event.rocketmq.consumer.max-attempts is set but there is no UndeliverableEventHandler bean. "
                    + "Declare one that records the message, or remove the limit; DDK does not drop messages on its own");
        }
        this.dispatcher = dispatcher;
        this.orderly = orderly;
        this.maxAttempts = maxAttempts;
        this.undeliverable = undeliverable;
        this.failures = failures;
    }

    /**
     * 依次处理一批消息，遇到要重试的就停下：后面的消息要等它。
     *
     * @return 这批消息是否全部消费完成
     */
    boolean process(String group, List<MessageExt> messages) {
        for (MessageExt message : messages) {
            if (!process(new Delivery(group, message))) {
                return false;
            }
        }
        messages.forEach(message -> failures.recovered(group, message));
        return true;
    }

    private boolean process(Delivery delivery) {
        boolean last = maxAttempts > 0 && delivery.attempt() >= maxAttempts;
        try {
            dispatch(delivery, last);
            return true;
        } catch (RuntimeException e) {
            if (last && handOver(delivery, e)) {
                failures.recovered(delivery.group(), delivery.message());
                return true;
            }
            failures.failed(delivery.group(), delivery.message(), delivery.attempt());
            report(delivery, e);
            return false;
        }
    }

    private void dispatch(Delivery delivery, boolean last) {
        MessageExt message = delivery.message();
        if (last) {
            dispatcher.dispatchToEach(delivery.group(), message.getTopic(), message.getTags(), delivery.headers(), delivery.body());
        } else {
            dispatcher.dispatch(delivery.group(), message.getTopic(), message.getTags(), delivery.headers(), delivery.body());
        }
    }

    private void report(Delivery delivery, RuntimeException failure) {
        if (orderly && delivery.attempt() >= STUCK_AFTER) {
            log.error("Consuming {} has failed {} times in a row; its queue waits until the message succeeds. "
                    + "Fix the cause, or set ddk.event.rocketmq.consumer.max-attempts with an UndeliverableEventHandler",
                    delivery, delivery.attempt(), failure);
        } else {
            log.warn("Consuming {} failed and will be retried", delivery, failure);
        }
    }

    private boolean handOver(Delivery delivery, RuntimeException failure) {
        UndeliverableEventHandler handler = undeliverable;
        if (handler == null) {
            return false;
        }
        try {
            handler.handle(delivery.undeliverable(failure));
        } catch (RuntimeException e) {
            log.error("UndeliverableEventHandler failed for {}; the message stays and is retried", delivery, e);
            return false;
        }
        log.warn("Consuming {} failed {} times; handed it to the UndeliverableEventHandler and moved on", delivery, delivery.attempt(), failure);
        return true;
    }

    /**
     * 一条消息的一次投递。
     */
    private record Delivery(
            String group,

            MessageExt message
    ) {

        /**
         * 第几次投递，从 1 开始。
         */
        int attempt() {
            return message.getReconsumeTimes() + 1;
        }

        Map<String, String> headers() {
            return message.getProperties() == null ? Map.of() : message.getProperties();
        }

        String body() {
            return new String(message.getBody(), StandardCharsets.UTF_8);
        }

        UndeliverableEvent undeliverable(RuntimeException failure) {
            return new UndeliverableEvent(group, message.getTopic(), message.getTags(), message.getMsgId(), Map.copyOf(headers()), body(),
                    attempt(), failure);
        }

        /**
         * 用在日志里。
         */
        @Override
        public String toString() {
            return message.getTopic() + ":" + message.getTags() + " [" + message.getMsgId() + "] in group " + group;
        }
    }
}
