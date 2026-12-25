package com.ddk.event.starter.consumer;

import com.ddk.core.context.Operator;
import com.ddk.core.context.OperatorContext;
import com.ddk.event.starter.inbox.IdempotentConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 应用声明的一个消费方，加上执行它需要的规则：声明是否合法、要不要这条消息、版本能不能接受、以谁的身份执行、要不要去重。
 */
final class Subscriber<T> {

    /**
     * 与分发器共用一个日志名：对使用者来说，跳过和拒绝都发生在分发的时候。
     */
    private static final Logger log = LoggerFactory.getLogger(IntegrationEventDispatcher.class);

    private static final int MAX_REPORTED_SKIPS = 256;

    private final IntegrationEventConsumer<T> consumer;

    private final JsonMapper jsonMapper;

    private final @Nullable IdempotentConsumer inbox;

    /**
     * 已经警告过的版本。并行发布期间每条新版本消息都会被旧消费方跳过，只在第一次警告，之后记 DEBUG；
     * 版本来自消息头，数量有上限，防止任意的版本值让集合无限增长。
     */
    private final Set<String> reportedSkips = ConcurrentHashMap.newKeySet();

    /**
     * @throws IllegalStateException 声明不完整、契约不合法，或者要求去重却没有可用的 {@code IdempotentConsumer}
     */
    Subscriber(IntegrationEventConsumer<T> consumer, JsonMapper jsonMapper, @Nullable IdempotentConsumer inbox) {
        this.consumer = consumer;
        this.jsonMapper = jsonMapper;
        this.inbox = inbox;
        if (consumer.source().isBlank() || consumer.group().isBlank()) {
            throw new IllegalStateException(className() + " must declare a group and a source");
        }
        try {
            consumer.contract();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(className() + " declares an invalid event contract: " + e.getMessage(), e);
        }
        if (!consumer.idempotent()) {
            return;
        }
        if (inbox == null) {
            throw new IllegalStateException(className() + " is idempotent but no IdempotentConsumer is available: set ddk.event.inbox.enabled=true");
        }
        if (consumer.consumerId().isBlank()) {
            throw new IllegalStateException(className()
                    + " is idempotent but has no consumer id (anonymous class?): override consumerId() with a stable name");
        }
    }

    boolean idempotent() {
        return consumer.idempotent();
    }

    /**
     * 去重表里的消费者名称：消费组加消费方标识。
     */
    String identity() {
        return identity(consumer);
    }

    static String identity(IntegrationEventConsumer<?> consumer) {
        return consumer.group() + ":" + consumer.consumerId();
    }

    String className() {
        return consumer.getClass().getName();
    }

    boolean wants(String group, String topic, @Nullable String tag, @Nullable String type) {
        return consumer.group().equals(group) && subscribesTo(topic, tag) && acceptsType(type);
    }

    private boolean subscribesTo(String topic, @Nullable String tag) {
        String source = consumer.source();
        int separator = source.indexOf(':');
        if (separator < 0) {
            return source.equals(topic);
        }
        return source.substring(0, separator).equals(topic) && source.substring(separator + 1).equals(tag);
    }

    private boolean acceptsType(@Nullable String type) {
        EventContract contract = consumer.contract();
        return contract == null || contract.type().equals(type);
    }

    /**
     * 版本检查在解析消息体之前：不认识的版本不能按消费方的类型解析。
     *
     * @return 因版本不符而跳过时为 false
     * @throws IllegalStateException 契约不接受这个版本并且选择了拒绝，或者消息缺少需要的消息头
     */
    boolean receive(EventHeaders headers, String json) {
        EventContract contract = consumer.contract();
        if (contract != null && !contract.versions().contains(headers.version())) {
            skip(contract, headers);
            return false;
        }
        if (consumer.runInEventTenant()) {
            OperatorContext.runAs(new Operator(IntegrationEventDispatcher.OPERATOR_ID, null, tenantOf(headers)), () -> handle(headers, json));
        } else {
            handle(headers, json);
        }
        return true;
    }

    private void skip(EventContract contract, EventHeaders headers) {
        String version = headers.describeVersion();
        String problem = className() + " accepts " + contract.type() + " versions " + contract.versions() + ", got " + version;
        if (contract.otherVersions() == EventContract.OtherVersions.REJECT) {
            throw new IllegalStateException(problem);
        }
        if (reportedSkips.size() < MAX_REPORTED_SKIPS && reportedSkips.add(version)) {
            log.warn("Skipped event [{}]: {}. Further events of this version for this consumer are logged at DEBUG", headers.id(), problem);
        } else {
            log.debug("Skipped event [{}]: {}", headers.id(), problem);
        }
    }

    private String tenantOf(EventHeaders headers) {
        String tenant = headers.tenant();
        if (tenant == null || tenant.isBlank()) {
            throw new IllegalStateException(className() + " runs in the event's tenant but the message has no "
                    + IntegrationEventDispatcher.EVENT_TENANT_HEADER + " header: declare @IntegrationEvent(tenant = ...) on the published event");
        }
        return tenant;
    }

    private void handle(EventHeaders headers, String json) {
        String eventId = headers.id();
        ReceivedEvent<T> event = new ReceivedEvent<>(eventId, headers.type(), headers.version(), jsonMapper.readValue(json, consumer.payloadType()));
        if (!consumer.idempotent() || inbox == null) {
            consumer.handle(event);
            return;
        }
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalStateException(className() + " is idempotent but the message has no " + IntegrationEventDispatcher.EVENT_ID_HEADER
                    + " header: declare @IntegrationEvent(id = ...) on the published event");
        }
        if (!inbox.handle(identity(), eventId, () -> consumer.handle(event))) {
            log.debug("Skipped duplicate event [{}] for {}", eventId, identity());
        }
    }
}
