package com.ddk.event.starter.maintenance;

import com.ddk.core.domain.IntegrationEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 场景：始终不成功的发布攒够了一批。它们留在 FAILED，又总是最早的，而 Modulith 先按发布时间取一批、再应用过滤条件。
 * 这里用真实的发布记录表验证后来的发布照样重投；取一批和过滤的先后是 Modulith 的实现，用模拟对象测不出来。
 */
@DisplayName("场景：到重投上限的发布占满一批")
@SpringBootTest(classes = ExhaustedPublicationsTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:exhausted-publications;DB_CLOSE_DELAY=-1",
        "spring.modulith.events.jdbc.schema-initialization.enabled=true",
        "ddk.event.maintenance.enabled=true",
        "ddk.event.maintenance.interval=100ms",
        "ddk.event.maintenance.resubmit-min-age=50ms",
        "ddk.event.maintenance.resubmit-batch-size=2",
        "ddk.event.maintenance.resubmit-max-attempts=2"
})
class ExhaustedPublicationsTest {

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BrokenChannel parcelEvents;

    @Test
    @DisplayName("后来只失败一次的发布照样送达；到上限的不再尝试，留在 FAILED")
    void laterPublicationsAreStillResubmitted() {
        List<String> hopeless = List.of("hopeless-1", "hopeless-2", "hopeless-3");
        hopeless.forEach(this::publish);
        await().atMost(Duration.ofSeconds(20)).until(() -> exhausted() == hopeless.size());

        publish("late");

        await().atMost(Duration.ofSeconds(20)).until(() -> parcelEvents.delivered.contains("late"));
        assertThat(parcelEvents.attempts).containsEntry("late", 2);
        assertThat(hopeless).allSatisfy(id -> assertThat(parcelEvents.attempts).containsEntry(id, 2));
        assertThat(exhausted()).isEqualTo(hopeless.size());
    }

    private void publish(String eventId) {
        transaction.executeWithoutResult(status -> publisher.publishEvent(new CrateShipped(eventId)));
    }

    private long exhausted() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM event_publication WHERE status = 'FAILED' AND completion_attempts >= 2", Long.class);
        return count == null ? 0 : count;
    }

    @IntegrationEvent(value = "parcelEvents", id = "eventId")
    record CrateShipped(
            String eventId
    ) {
    }

    /**
     * {@code hopeless} 开头的事件每次都失败，其他的第一次失败、第二次成功。
     */
    static final class BrokenChannel implements MessageChannel {

        final Map<String, Integer> attempts = new ConcurrentHashMap<>();

        final List<String> delivered = new CopyOnWriteArrayList<>();

        @Override
        public boolean send(Message<?> message, long timeout) {
            String id = eventId(message.getPayload());
            int attempt = attempts.merge(id, 1, Integer::sum);
            if (id.startsWith("hopeless") || attempt == 1) {
                throw new IllegalStateException("broker rejected " + id);
            }
            delivered.add(id);
            return true;
        }

        private static String eventId(Object payload) {
            String text = payload instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : payload.toString();
            return text.replaceAll(".*?((?:hopeless-\\d)|late).*", "$1");
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {

        @Bean
        BrokenChannel parcelEvents() {
            return new BrokenChannel();
        }
    }
}
