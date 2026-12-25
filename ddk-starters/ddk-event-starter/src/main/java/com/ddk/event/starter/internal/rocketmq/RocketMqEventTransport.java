package com.ddk.event.starter.internal.rocketmq;

import com.ddk.event.starter.internal.EventObservations;
import com.ddk.event.starter.internal.publish.IntegrationEventRouting;
import io.micrometer.observation.Observation;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.MessageQueueSelector;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.selector.SelectMessageQueueByHash;
import org.apache.rocketmq.common.message.Message;
import org.jspecify.annotations.Nullable;
import org.springframework.expression.EvaluationContext;
import org.springframework.modulith.events.EventExternalizationConfiguration;
import org.springframework.modulith.events.RoutingTarget;
import org.springframework.modulith.events.support.BrokerRouting;
import org.springframework.modulith.events.support.EventExternalizationTransport;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

/**
 * 把 Spring Modulith 外发的事件发送到 RocketMQ。
 * <p>
 * 投递目标按 RocketMQ 的惯例写成 {@code topic} 或 {@code topic:tag}。有 key 的事件按 key 哈希选队列，同一个聚合的事件落在同一个队列里，
 * 与 Kafka 按 key 分区一样保持顺序；key 同时写进消息的 keys，便于在控制台按业务标识查消息。事件的消息头写成用户属性。
 * 每次发送都是一次观测：应用里有链路追踪时，链路上下文随用户属性一起发出去，消费方据此接上同一条链路。
 * 发送结果不是 {@link SendStatus#SEND_OK} 时按失败处理：发布记录保留为未完成，重投可能产生重复，由消费端幂等兜底。
 */
public final class RocketMqEventTransport implements EventExternalizationTransport {

    private static final MessageQueueSelector BY_KEY = new SelectMessageQueueByHash();

    private final DefaultMQProducer producer;

    private final EventExternalizationConfiguration configuration;

    private final JsonMapper mapper;

    private final EvaluationContext context;

    private final EventObservations observations;

    public RocketMqEventTransport(DefaultMQProducer producer, EventExternalizationConfiguration configuration, JsonMapper mapper,
            EvaluationContext context) {
        this(producer, configuration, mapper, context, EventObservations.NOOP);
    }

    public RocketMqEventTransport(DefaultMQProducer producer, EventExternalizationConfiguration configuration, JsonMapper mapper,
            EvaluationContext context, EventObservations observations) {
        this.observations = observations;
        this.producer = producer;
        this.configuration = configuration;
        this.mapper = mapper;
        this.context = context;
    }

    @Override
    public CompletableFuture<?> externalize(Object payload, RoutingTarget target) {
        BrokerRouting routing = BrokerRouting.of(target, context);
        String key = routing.getKey(payload);
        Message message = message(routing.getTarget(payload), key, payload);

        Observation observation = observations.startPublish(message.getTopic(), message::putUserProperty);
        CompletableFuture<SendResult> result = new CompletableFuture<>();
        result.whenComplete((sent, failure) -> {
            if (failure != null) {
                observation.error(failure);
            }
            observation.stop();
        });
        try {
            SendCallback callback = completing(result, message.getTopic());
            if (key == null) {
                producer.send(message, callback);
            } else {
                producer.send(message, BY_KEY, key, callback);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result.completeExceptionally(e);
        } catch (Exception e) {
            result.completeExceptionally(e);
        }
        return result.exceptionallyCompose(failure -> CompletableFuture.failedFuture(new IllegalStateException(describe(message), failure)));
    }

    /**
     * broker 没有确认成功的发送也算失败。
     */
    private static SendCallback completing(CompletableFuture<SendResult> result, String topic) {
        return new SendCallback() {

            @Override
            public void onSuccess(SendResult sendResult) {
                if (sendResult.getSendStatus() == SendStatus.SEND_OK) {
                    result.complete(sendResult);
                } else {
                    result.completeExceptionally(new IllegalStateException("RocketMQ send to " + topic + " finished with " + sendResult.getSendStatus()));
                }
            }

            @Override
            public void onException(Throwable failure) {
                result.completeExceptionally(failure);
            }
        };
    }

    /**
     * Spring 与 Modulith 记录投递失败时只写异常，不写是哪个事件，所以由异常说明。
     */
    private static String describe(Message message) {
        String type = message.getUserProperty(IntegrationEventRouting.EVENT_TYPE_HEADER);
        String id = message.getUserProperty(IntegrationEventRouting.EVENT_ID_HEADER);
        String destination = message.getTags() == null ? message.getTopic() : message.getTopic() + ":" + message.getTags();
        return "Sending " + (type == null ? "a message" : "event " + type) + (id == null ? "" : " [" + id + "]") + " to RocketMQ topic "
                + destination + " failed; its publication stays incomplete and can be resubmitted";
    }

    Message message(String destination, @Nullable String key, Object payload) {
        int separator = destination.indexOf(':');
        String topic = separator < 0 ? destination : destination.substring(0, separator);
        String tag = separator < 0 ? "" : destination.substring(separator + 1);

        Message message = new Message(topic, tag, body(payload));
        if (key != null) {
            message.setKeys(key);
        }
        configuration.getHeadersFor(payload).forEach((name, value) -> message.putUserProperty(name, String.valueOf(value)));
        return message;
    }

    private byte[] body(Object payload) {
        if (payload instanceof byte[] bytes) {
            return bytes;
        }
        if (payload instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        return mapper.writeValueAsBytes(payload);
    }
}
