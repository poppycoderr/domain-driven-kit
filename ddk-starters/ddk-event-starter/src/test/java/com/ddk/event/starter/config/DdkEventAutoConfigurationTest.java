package com.ddk.event.starter.config;

import com.ddk.core.domain.AbstractDomainEvent;
import com.ddk.core.domain.AggregateRoot;
import com.ddk.core.domain.DomainEvent;
import com.ddk.core.domain.DomainEventPublisher;
import com.ddk.core.domain.Identifier;
import com.ddk.core.jackson.IdentifierJacksonModule;
import com.ddk.event.starter.internal.publish.SpringDomainEventPublisher;
import org.junit.jupiter.api.DisplayName;
import com.ddk.event.starter.internal.maintenance.EventMaintenance;
import com.ddk.event.starter.internal.maintenance.MaintenanceLock;
import com.ddk.event.starter.internal.maintenance.PublicationMetrics;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import org.springframework.modulith.events.FailedEventPublications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("领域事件 starter 自动装配")
@ExtendWith(OutputCaptureExtension.class)
class DdkEventAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DdkEventAutoConfiguration.class));

    static final class OrderId extends Identifier<Long> {
        private OrderId(Long value) {
            super(value);
        }

        static OrderId of(Long value) {
            return new OrderId(value);
        }
    }

    static final class OrderPaidEvent extends AbstractDomainEvent {
        private final OrderId orderId;

        OrderPaidEvent(OrderId orderId) {
            this.orderId = orderId;
        }

        OrderId orderId() {
            return orderId;
        }
    }

    static final class Order extends AggregateRoot<OrderId> {
        Order(OrderId id) {
            super(id);
        }

        void markPaid() {
            registerEvent(new OrderPaidEvent(id()));
        }
    }

    /**
     * 收集所有 DomainEvent，验证事件真的走到了 Spring 的事件总线。
     * <p>
     * 领域事件不是 {@code ApplicationEvent} 的子类，Spring 会把它包进
     * {@code PayloadApplicationEvent}；用 {@code @EventListener} 声明载荷类型即可，
     * 订阅方不需要感知这层包装。
     */
    static final class RecordingListener {
        final List<DomainEvent> received = new ArrayList<>();

        @EventListener
        void on(DomainEvent event) {
            received.add(event);
        }
    }

    @Configuration
    static class ListenerConfig {
        @Bean
        RecordingListener recordingListener() {
            return new RecordingListener();
        }
    }

    @Test
    @DisplayName("默认注册 DomainEventPublisher")
    void registersPublisherByDefault() {
        runner.run(context -> assertThat(context)
                .hasSingleBean(DomainEventPublisher.class)
                .getBean(DomainEventPublisher.class)
                .isInstanceOf(SpringDomainEventPublisher.class));
    }

    @Test
    @DisplayName("ddk.event.enabled=false 时不注册，仓储会静默跳过事件发布")
    void canBeDisabled() {
        runner.withPropertyValues("ddk.event.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(DomainEventPublisher.class));
    }

    @Test
    @DisplayName("使用方自定义的发布器优先")
    void userBeanWins() {
        DomainEventPublisher custom = event -> {
        };
        runner.withBean(DomainEventPublisher.class, () -> custom)
                .run(context -> assertThat(context.getBean(DomainEventPublisher.class)).isSameAs(custom));
    }

    @Test
    @DisplayName("事件经由 Spring 事件总线送达订阅方")
    void publishesToApplicationEventBus() {
        runner.withUserConfiguration(ListenerConfig.class).run(context -> {
            DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
            RecordingListener listener = context.getBean(RecordingListener.class);

            publisher.publish(new OrderPaidEvent(OrderId.of(1L)));

            assertThat(listener.received).hasSize(1);
            assertThat(listener.received.getFirst()).isInstanceOf(OrderPaidEvent.class);
        });
    }

    @Test
    @DisplayName("publishEventsOf 排空聚合上的事件，一次全部发出")
    void drainsAggregate() {
        runner.withUserConfiguration(ListenerConfig.class).run(context -> {
            DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
            RecordingListener listener = context.getBean(RecordingListener.class);

            Order order = new Order(OrderId.of(1L));
            order.markPaid();
            order.markPaid();

            publisher.publishEventsOf(order);

            assertThat(listener.received).hasSize(2);
            assertThat(order.hasDomainEvents()).as("排空后聚合上不应再有待发布事件").isFalse();

            publisher.publishEventsOf(order);
            assertThat(listener.received).as("再次调用不应重复发布").hasSize(2);
        });
    }

    @Test
    @DisplayName("publishEventsOf 对 null 与无事件的聚合都安全")
    void nullSafe() {
        runner.run(context -> {
            DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
            publisher.publishEventsOf(null);
            publisher.publishEventsOf(new Order(OrderId.of(1L)));
            publisher.publish(null);
        });
    }

    @Test
    @DisplayName("事件序列化时类型化标识写成原始值，并能读回")
    void registersIdentifierJsonModule() {
        runner.withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class)).run(context -> {
            assertThat(context).hasSingleBean(IdentifierJacksonModule.class);
            JsonMapper mapper = context.getBean(JsonMapper.class);
            assertThat(mapper.writeValueAsString(OrderId.of(9L))).isEqualTo("9");
            assertThat(mapper.readValue("9", OrderId.class)).isEqualTo(OrderId.of(9L));
        });
    }

    @Test
    void maintenanceIsOffByDefaultAndUsesShedLockWhenALockProviderExists() {
        runner.run(context -> assertThat(context).doesNotHaveBean(EventMaintenance.class));
        runner.withPropertyValues("ddk.event.maintenance.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(EventMaintenance.class);
            assertThat(context.getBean(MaintenanceLock.class).distributed()).isFalse();
        });
        runner.withPropertyValues("ddk.event.maintenance.enabled=true")
                .withBean(LockProvider.class, () -> configuration -> java.util.Optional.empty())
                .run(context -> assertThat(context.getBean(MaintenanceLock.class).distributed()).isTrue());
        runner.withPropertyValues("ddk.event.maintenance.enabled=true", "ddk.event.maintenance.resubmit-batch-size=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void publicationMetricsAreOnByDefaultAndCanBeTurnedOff() {
        runner.run(context -> assertThat(context).hasSingleBean(PublicationMetrics.class));
        runner.withPropertyValues("ddk.event.metrics.publications.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(PublicationMetrics.class));
        runner.withPropertyValues("ddk.event.metrics.publications.interval=10ms")
                .run(context -> assertThat(context).hasFailed());
    }

    /**
     * 实例被杀时正在投递的发布停在 PUBLISHED 一类的状态，不开陈旧检测就永远没有人处理。
     */
    @Test
    void maintenanceWarnsAboutStatesWithoutAStalenessCheck(CapturedOutput output) {
        ApplicationContextRunner maintenance = runner.withPropertyValues("ddk.event.maintenance.enabled=true")
                .withBean(FailedEventPublications.class, () -> mock(FailedEventPublications.class));
        maintenance.withPropertyValues("spring.modulith.events.staleness.published=5m").run(context -> assertThat(context).hasNotFailed());
        assertThat(output).contains("does not check these states for stale publications: processing, resubmitted. "
                + "Set spring.modulith.events.staleness.processing, spring.modulith.events.staleness.resubmitted");

        int warned = output.getAll().length();
        maintenance.withPropertyValues("spring.modulith.events.staleness.published=5m", "spring.modulith.events.staleness.processing=5m",
                "spring.modulith.events.staleness.resubmitted=5m").run(context -> assertThat(context).hasNotFailed());
        maintenance.withPropertyValues("ddk.event.maintenance.resubmit-failed=false").run(context -> assertThat(context).hasNotFailed());
        maintenance.withPropertyValues("spring.modulith.events.jdbc.use-legacy-structure=true").run(context -> assertThat(context).hasNotFailed());
        assertThat(output.getAll().substring(warned)).doesNotContain("stale publications");
    }
}
