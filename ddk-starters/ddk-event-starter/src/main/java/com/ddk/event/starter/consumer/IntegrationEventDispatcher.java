package com.ddk.event.starter.consumer;

import com.ddk.event.starter.inbox.IdempotentConsumer;
import com.ddk.event.starter.internal.EventObservations;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把收到的消息分发给消费方，与消息从哪里来无关。
 * <p>
 * DDK 自带的 RocketMQ 消费者和进程内转发都调用它；接入其他消息中间件时，在自己的监听器里调用 {@link #dispatch} 即可复用
 * 消息体解析、消息头读取、去重，以及链路的接续：发布方写进消息头的链路上下文在这里取出，处理过程接在同一条链路上。
 */
public class IntegrationEventDispatcher {

    public static final String EVENT_ID_HEADER = "ddk-event-id";

    public static final String EVENT_TYPE_HEADER = "ddk-event-type";

    public static final String EVENT_VERSION_HEADER = "ddk-event-version";

    public static final String EVENT_TENANT_HEADER = "ddk-event-tenant";

    /**
     * 在事件租户里处理时的操作者标识，见 {@link IntegrationEventConsumer#runInEventTenant()}。
     */
    public static final String OPERATOR_ID = "ddk-event";

    private static final Logger log = LoggerFactory.getLogger(IntegrationEventDispatcher.class);

    private final List<IntegrationEventConsumer<?>> consumers;

    private final List<Subscriber<?>> subscribers;

    private final EventObservations observations;

    /**
     * @throws IllegalStateException 有消费方要求去重，但没有可用的 {@code IdempotentConsumer}
     */
    public IntegrationEventDispatcher(List<IntegrationEventConsumer<?>> consumers, JsonMapper jsonMapper,
            @Nullable IdempotentConsumer idempotentConsumer) {
        this(consumers, jsonMapper, idempotentConsumer, ObservationRegistry.NOOP);
    }

    /**
     * @param observationRegistry 处理过程的观测登记在这里；应用里有链路追踪时，处理过程接在发布方的链路上
     * @throws IllegalStateException 有消费方要求去重，但没有可用的 {@code IdempotentConsumer}
     */
    public IntegrationEventDispatcher(List<IntegrationEventConsumer<?>> consumers, JsonMapper jsonMapper,
            @Nullable IdempotentConsumer idempotentConsumer, ObservationRegistry observationRegistry) {
        this.observations = new EventObservations(observationRegistry);
        this.consumers = List.copyOf(consumers);
        this.subscribers = this.consumers.stream().<Subscriber<?>>map(consumer -> new Subscriber<>(consumer, jsonMapper, idempotentConsumer)).toList();
        requireDistinctIdentities(subscribers);
    }

    /**
     * 两个去重的消费方用了同一个标识，一个处理过的事件另一个就会跳过。
     */
    private static void requireDistinctIdentities(List<Subscriber<?>> subscribers) {
        Map<String, Subscriber<?>> identities = new HashMap<>();
        for (Subscriber<?> subscriber : subscribers) {
            Subscriber<?> clash = subscriber.idempotent() ? identities.putIfAbsent(subscriber.identity(), subscriber) : null;
            if (clash != null) {
                throw new IllegalStateException("Idempotent consumers " + clash.className() + " and " + subscriber.className()
                        + " share the identity " + subscriber.identity() + ", so one would skip every event the other handled. "
                        + "Override consumerId() on one of them with a stable name");
            }
        }
    }

    /**
     * 去重表里的消费者名称：消费组加消费方标识。
     */
    static String inboxName(IntegrationEventConsumer<?> consumer) {
        return Subscriber.identity(consumer);
    }

    public List<IntegrationEventConsumer<?>> consumers() {
        return consumers;
    }

    /**
     * 分发给指定消费组里订阅了这个主题和标签、并且接受这个事件类型的全部消费方。任何一个消费方失败都会抛出异常，由调用方决定是否重投；
     * 重投时已经成功的消费方会再执行一次，这正是处理逻辑必须可重复执行的原因。
     *
     * @return 处理了这条消息的消费方数量，不含因版本不符而跳过的
     * @throws IllegalStateException 消费方的契约不接受这个版本，并且选择了拒绝
     */
    public int dispatch(String group, String topic, @Nullable String tag, Map<String, String> headers, String json) {
        return deliver(group, topic, tag, headers, json, IntegrationEventDispatcher::untilFirstFailure);
    }

    /**
     * 与 {@link #dispatch} 相同，但一个消费方失败之后仍然执行其余的，最后抛出第一个异常，其余的附在它上面。
     * <p>
     * 用于一条消息不会再重投的时候：{@link #dispatch} 遇到失败就停下，等重投时再轮到后面的消费方；
     * 没有下一次投递时，排在后面的消费方就再也收不到这条消息。
     */
    public int dispatchToEach(String group, String topic, @Nullable String tag, Map<String, String> headers, String json) {
        return deliver(group, topic, tag, headers, json, IntegrationEventDispatcher::toEveryOne);
    }

    private int deliver(String group, String topic, @Nullable String tag, Map<String, String> headers, String json, FailurePolicy policy) {
        EventHeaders eventHeaders = new EventHeaders(headers);
        List<Subscriber<?>> matching = subscribers.stream().filter(subscriber -> subscriber.wants(group, topic, tag, eventHeaders.type())).toList();
        if (matching.isEmpty()) {
            return 0;
        }
        return observations.consume(group, topic, headers, () -> policy.deliver(matching, eventHeaders, json));
    }

    private static int untilFirstFailure(List<Subscriber<?>> subscribers, EventHeaders headers, String json) {
        int handled = 0;
        for (Subscriber<?> subscriber : subscribers) {
            if (subscriber.receive(headers, json)) {
                handled++;
            }
        }
        return handled;
    }

    private static int toEveryOne(List<Subscriber<?>> subscribers, EventHeaders headers, String json) {
        int handled = 0;
        RuntimeException first = null;
        for (Subscriber<?> subscriber : subscribers) {
            try {
                if (subscriber.receive(headers, json)) {
                    handled++;
                }
            } catch (RuntimeException e) {
                log.warn("Consumer [{}] failed event [{}] on its last delivery", subscriber.identity(), headers.id(), e);
                if (first == null) {
                    first = e;
                } else if (first != e) {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
        return handled;
    }

    /**
     * 一个消费方失败之后，后面的还要不要执行。
     */
    @FunctionalInterface
    private interface FailurePolicy {

        /**
         * @return 处理了这条消息的消费方数量
         */
        int deliver(List<Subscriber<?>> subscribers, EventHeaders headers, String json);
    }
}
