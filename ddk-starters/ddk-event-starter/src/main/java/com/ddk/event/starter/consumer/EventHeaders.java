package com.ddk.event.starter.consumer;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * 消息头里 DDK 约定的那几项。
 */
record EventHeaders(
        Map<String, String> values
) {

    @Nullable String id() {
        return values.get(IntegrationEventDispatcher.EVENT_ID_HEADER);
    }

    @Nullable String type() {
        return values.get(IntegrationEventDispatcher.EVENT_TYPE_HEADER);
    }

    @Nullable String tenant() {
        return values.get(IntegrationEventDispatcher.EVENT_TENANT_HEADER);
    }

    /**
     * 没有版本头，或者版本不是数字时为 0。
     */
    int version() {
        String version = values.get(IntegrationEventDispatcher.EVENT_VERSION_HEADER);
        try {
            return version == null ? 0 : Integer.parseInt(version);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 版本头的原文，用在日志和异常里。
     */
    String describeVersion() {
        String version = values.get(IntegrationEventDispatcher.EVENT_VERSION_HEADER);
        return version == null ? "a message without " + IntegrationEventDispatcher.EVENT_VERSION_HEADER : "version " + version;
    }
}
