package com.ddk.event.starter.internal.rocketmq;

import com.ddk.event.starter.consumer.IntegrationEventConsumer;
import com.ddk.event.starter.consumer.IntegrationEventDispatcher;
import com.ddk.event.starter.consumer.UndeliverableEventHandler;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.ConsumeOrderlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.consumer.listener.MessageListenerOrderly;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 为声明的消费方创建 RocketMQ 消费者：每个消费组一个，订阅这个组关心的全部主题和标签。
 * <p>
 * 默认顺序消费。DDK 发消息时按 key 选队列，同一个聚合的事件在同一个队列里，顺序消费保证它们按发出的顺序被处理；
 * 处理失败时稍后重试当前队列，而不是跳过这条消息去处理后面的。不需要顺序时可以改成并发消费，失败的消息单独重投。
 * <p>
 * 在所有单例就绪之后才开始消费，应用关闭时先停止消费。
 * <p>
 * 收到的消息交给 {@link MessageProcessor} 处理，失败了几次由 {@link QueueFailures} 记着。
 * 设置了失败上限又是并发消费时，把 RocketMQ 的重投上限设成同一个数，消息先到这里，再轮到死信队列。
 */
public class RocketMqEventConsumers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RocketMqEventConsumers.class);

    static final int STUCK_AFTER = MessageProcessor.STUCK_AFTER;

    static final Duration STALE_AFTER = QueueFailures.STALE_AFTER;

    private final IntegrationEventDispatcher dispatcher;

    private final String nameServer;

    private final boolean orderly;

    private final List<DefaultMQPushConsumer> consumers = new ArrayList<>();

    private final QueueFailures failures;

    private final MessageProcessor processor;

    private final int maxAttempts;

    private volatile boolean running;

    public RocketMqEventConsumers(IntegrationEventDispatcher dispatcher, String nameServer, boolean orderly) {
        this(dispatcher, nameServer, orderly, 0, null);
    }

    public RocketMqEventConsumers(IntegrationEventDispatcher dispatcher, String nameServer, boolean orderly, int maxAttempts,
                                  @Nullable UndeliverableEventHandler undeliverable) {
        this(dispatcher, nameServer, orderly, maxAttempts, undeliverable, Clock.systemUTC());
    }

    RocketMqEventConsumers(IntegrationEventDispatcher dispatcher, String nameServer, boolean orderly, Clock clock) {
        this(dispatcher, nameServer, orderly, 0, null, clock);
    }

    RocketMqEventConsumers(IntegrationEventDispatcher dispatcher, String nameServer, boolean orderly, int maxAttempts,
                           @Nullable UndeliverableEventHandler undeliverable, Clock clock) {
        this.dispatcher = dispatcher;
        this.nameServer = nameServer;
        this.orderly = orderly;
        this.maxAttempts = maxAttempts;
        this.failures = new QueueFailures(clock);
        this.processor = new MessageProcessor(dispatcher, orderly, maxAttempts, undeliverable, failures);
    }

    @Override
    public void start() {
        subscriptions(dispatcher.consumers()).forEach((group, topics) -> consumers.add(subscribe(group, topics)));
        running = true;
    }

    /**
     * 消费组 → 主题 → 标签。某个主题上有消费方没有指定标签时，订阅该主题的全部标签。
     */
    static Map<String, Map<String, Set<String>>> subscriptions(List<IntegrationEventConsumer<?>> declared) {
        Map<String, Map<String, Set<String>>> subscriptions = new LinkedHashMap<>();
        for (IntegrationEventConsumer<?> consumer : declared) {
            String[] source = consumer.source().split(":", 2);
            subscriptions.computeIfAbsent(consumer.group(), group -> new LinkedHashMap<>())
                    .computeIfAbsent(source[0], topic -> new LinkedHashSet<>())
                    .add(source.length > 1 ? source[1] : "*");
        }
        return subscriptions;
    }

    static String expression(Set<String> tags) {
        return tags.contains("*") ? "*" : String.join(" || ", tags);
    }

    private DefaultMQPushConsumer subscribe(String group, Map<String, Set<String>> topics) {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(nameServer);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        if (orderly) {
            consumer.registerMessageListener((MessageListenerOrderly) (messages, context) ->
                    consume(group, messages) ? ConsumeOrderlyStatus.SUCCESS : ConsumeOrderlyStatus.SUSPEND_CURRENT_QUEUE_A_MOMENT);
        } else {
            if (maxAttempts > 0) {
                consumer.setMaxReconsumeTimes(maxAttempts);
            }
            consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) ->
                    consume(group, messages) ? ConsumeConcurrentlyStatus.CONSUME_SUCCESS : ConsumeConcurrentlyStatus.RECONSUME_LATER);
        }
        try {
            for (Map.Entry<String, Set<String>> topic : topics.entrySet()) {
                consumer.subscribe(topic.getKey(), expression(topic.getValue()));
            }
            consumer.start();
        } catch (MQClientException e) {
            throw new IllegalStateException("Failed to start the RocketMQ consumer of group " + group, e);
        }
        log.info("Consuming {} as group {} ({})", topics, group, orderly ? "orderly" : "concurrently");
        topics.keySet().forEach(topic -> warnIfMissing(consumer, group, topic));
        return consumer;
    }

    /**
     * 主题不存在时，客户端不报错，每 30 秒重新查一次路由：发布方第一次发送才建出主题的话，头几条消息要等这么久，看起来像丢了。
     */
    private static void warnIfMissing(DefaultMQPushConsumer consumer, String group, String topic) {
        try {
            consumer.fetchSubscribeMessageQueues(topic);
        } catch (MQClientException e) {
            log.warn("Topic {} was not found, so group {} receives nothing from it yet. The client looks for it again every {} seconds, and messages "
                    + "sent meanwhile arrive after that. Create topics before starting their consumers ({})", topic, group,
                    consumer.getPollNameServerInterval() / 1000, e.getErrorMessage());
        }
    }

    boolean consume(String group, List<MessageExt> messages) {
        return processor.process(group, messages);
    }

    /**
     * 一个消费组里连续失败最多的队列失败了几次；没有正在失败的队列时为 0。见 {@link QueueFailures}。
     */
    public int consecutiveFailures(String group) {
        return failures.longest(group);
    }

    /**
     * 声明了消费方的消费组。
     */
    public Set<String> groups() {
        return subscriptions(dispatcher.consumers()).keySet();
    }

    @Override
    public void stop() {
        consumers.forEach(DefaultMQPushConsumer::shutdown);
        consumers.clear();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
