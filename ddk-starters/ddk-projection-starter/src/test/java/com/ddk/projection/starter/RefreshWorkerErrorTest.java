package com.ddk.projection.starter;

import com.ddk.projection.starter.internal.PendingRefreshes;
import com.ddk.projection.starter.internal.RefreshWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@DisplayName("投影的定时清扫")
class RefreshWorkerErrorTest {

    @Test
    @DisplayName("刷新时抛出 Error 之后清扫继续，标记在租约过期后再次刷新")
    void sweepingGoesOnAfterAnError() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:worker-error;DB_CLOSE_DELAY=-1", "sa", "");
        PendingRefreshes pending = new PendingRefreshes(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource),
                "ddk_projection_pending", Clock.systemUTC());
        pending.prepare(true);
        AtomicInteger refreshes = new AtomicInteger();
        Projection projection = new Projection() {

            @Override
            public String name() {
                return "orders";
            }

            @Override
            public void refresh(String id) {
                if (refreshes.incrementAndGet() == 1) {
                    throw new NoClassDefFoundError("com/acme/Missing");
                }
            }
        };
        RefreshWorker worker = new RefreshWorker(List.of(projection), pending, 10, Duration.ofMillis(100), Duration.ofMillis(100),
                Duration.ofSeconds(1), Duration.ofSeconds(1));
        worker.start();
        try {
            // 不唤醒 worker，让出错的那一次发生在定时的轮次里
            pending.mark("orders", "", "1");

            await().atMost(Duration.ofSeconds(15)).until(() -> pending.count("orders") == 0);
            assertThat(refreshes).hasValue(2);
        } finally {
            worker.stop();
        }
    }
}
