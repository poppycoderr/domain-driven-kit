package com.ddk.event.starter.consumer;

import com.ddk.core.domain.IntegrationEvent;
import com.ddk.test.containers.DdkContainers;
import com.ddk.test.containers.RocketMqContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 场景：同一个消费组里两个消费方收同一条消息，前一个始终失败。消息达到失败上限后被交出去，整条算消费完成，
 * 后一个消费方不能因此漏掉它。
 * <p>
 * {@code @DirtiesContext} 让应用上下文在容器停止之前关闭，消费者才能正常退出。
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
@DisplayName("场景：同组有一个消费方始终失败（RocketMQ）")
@SpringBootTest(classes = FailingConsumerInAGroupTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:failing-consumer;DB_CLOSE_DELAY=-1",
        "spring.modulith.events.jdbc.schema-initialization.enabled=true",
        "spring.autoconfigure.exclude=org.springframework.modulith.events.messaging.SpringMessagingEventExternalizerConfiguration",
        "ddk.event.inbox.enabled=true",
        "ddk.event.rocketmq.producer-group=failing-consumer-test",
        "ddk.event.rocketmq.consumer.max-attempts=2"
})
class FailingConsumerInAGroupTest {

    private static final String TOPIC = "return-events";

    @Container
    static final RocketMqContainer ROCKETMQ = DdkContainers.rocketmq();

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private RefundConsumer refunds;

    @Autowired
    private RestockConsumer restocks;

    @Autowired
    private Undeliverable undeliverable;

    @DynamicPropertySource
    static void rocketmq(DynamicPropertyRegistry registry) {
        registry.add("ddk.event.rocketmq.name-server", ROCKETMQ::getNameServer);
    }

    @BeforeAll
    static void topic() {
        ROCKETMQ.createTopic(TOPIC, 1);
    }

    @Test
    @DisplayName("消息交给处理器一次；健康的消费方恰好处理一次；后面的消息照常消费")
    void theHealthyConsumerDoesNotMissTheMessage() {
        publish("evt-broken");
        await().atMost(Duration.ofSeconds(120)).until(() -> !undeliverable.events.isEmpty());

        refunds.failing = false;
        publish("evt-fine");
        await().atMost(Duration.ofSeconds(120)).until(() -> restocks.received.contains("evt-fine"));

        assertThat(restocks.received).containsExactly("evt-broken", "evt-fine");
        assertThat(undeliverable.events).singleElement().satisfies(event -> {
            assertThat(event.group()).isEqualTo("warehouse");
            assertThat(event.attempts()).isEqualTo(2);
            assertThat(event.headers()).containsEntry("ddk-event-id", "evt-broken");
        });
        assertThat(refunds.attempts).as("two failures, then the next message").hasValue(3);
    }

    private void publish(String eventId) {
        transaction.executeWithoutResult(status -> publisher.publishEvent(new CrateReturned(eventId, 7L)));
    }

    @IntegrationEvent(value = TOPIC, key = "orderId", id = "eventId")
    record CrateReturned(
            String eventId,

            Long orderId
    ) {
    }

    abstract static class WarehouseConsumer implements IntegrationEventConsumer<CrateReturned> {

        @Override
        public String group() {
            return "warehouse";
        }

        @Override
        public String source() {
            return TOPIC;
        }

        @Override
        public Class<CrateReturned> payloadType() {
            return CrateReturned.class;
        }
    }

    static class RefundConsumer extends WarehouseConsumer {

        final AtomicInteger attempts = new AtomicInteger();

        volatile boolean failing = true;

        @Override
        public void handle(ReceivedEvent<CrateReturned> event) {
            attempts.incrementAndGet();
            if (failing) {
                throw new IllegalStateException("refund service down");
            }
        }
    }

    static class RestockConsumer extends WarehouseConsumer {

        final List<String> received = new CopyOnWriteArrayList<>();

        @Override
        public boolean idempotent() {
            return true;
        }

        @Override
        public void handle(ReceivedEvent<CrateReturned> event) {
            received.add(event.payload().eventId());
        }
    }

    static class Undeliverable implements UndeliverableEventHandler {

        final List<UndeliverableEvent> events = new CopyOnWriteArrayList<>();

        @Override
        public void handle(UndeliverableEvent event) {
            events.add(event);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {

        @Bean
        @Order(1)
        RefundConsumer refundConsumer() {
            return new RefundConsumer();
        }

        @Bean
        @Order(2)
        RestockConsumer restockConsumer() {
            return new RestockConsumer();
        }

        @Bean
        Undeliverable undeliverable() {
            return new Undeliverable();
        }
    }
}
