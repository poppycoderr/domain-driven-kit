package com.ddk.event.starter.config;

import com.ddk.event.starter.consumer.IntegrationEventDispatcher;
import com.ddk.event.starter.consumer.UndeliverableEventHandler;
import com.ddk.event.starter.internal.rocketmq.RocketMqConsumerMetrics;
import com.ddk.event.starter.internal.rocketmq.RocketMqEventConsumers;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 从 RocketMQ 消费集成事件：应用声明了消费方，并且配置了 {@code ddk.event.rocketmq.name-server} 时生效。
 *
 * @author Elijah Du
 */
@AutoConfiguration(after = DdkEventConsumerAutoConfiguration.class)
@ConditionalOnClass(DefaultMQPushConsumer.class)
@ConditionalOnProperty(prefix = DdkEventProperties.PREFIX, name = "enabled", matchIfMissing = true)
public class DdkRocketMqEventConsumerAutoConfiguration {

    @Bean
    @ConditionalOnBean(IntegrationEventDispatcher.class)
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = DdkEventProperties.PREFIX + ".rocketmq", name = "name-server")
    @ConditionalOnProperty(prefix = DdkEventProperties.PREFIX + ".rocketmq.consumer", name = "enabled", havingValue = "true", matchIfMissing = true)
    RocketMqEventConsumers ddkRocketMqEventConsumers(IntegrationEventDispatcher dispatcher, DdkEventProperties properties,
                                                     ObjectProvider<UndeliverableEventHandler> undeliverable) {
        DdkEventProperties.RocketMq rocketmq = properties.getRocketmq();
        String nameServer = rocketmq.getNameServer();
        if (nameServer == null) {
            throw new IllegalStateException("ddk.event.rocketmq.name-server must not be empty");
        }
        DdkEventProperties.RocketMq.Consumer consumer = rocketmq.getConsumer();
        return new RocketMqEventConsumers(dispatcher, nameServer, consumer.isOrderly(), consumer.getMaxAttempts(), undeliverable.getIfAvailable());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(MeterRegistry.class)
    static class ConsumerMetricsConfiguration {

        @Bean
        @ConditionalOnMissingBean
        RocketMqConsumerMetrics ddkRocketMqConsumerMetrics(ObjectProvider<MeterRegistry> registry, ObjectProvider<RocketMqEventConsumers> consumers) {
            return new RocketMqConsumerMetrics(registry, consumers);
        }
    }
}
