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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("投影 worker 停止")
class RefreshWorkerStopTest {

    @Test
    @DisplayName("等正在刷新的那一条做完并确认，不再领取后面的；剩下的标记没有租约，别的实例马上可以处理")
    void finishesTheCurrentRefreshAndClaimsNoOther() throws InterruptedException {
        DriverManagerDataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:worker-stop;DB_CLOSE_DELAY=-1", "sa", "");
        PendingRefreshes pending = new PendingRefreshes(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource),
                "ddk_projection_pending", Clock.systemUTC());
        pending.prepare(true);
        for (int id = 1; id <= 5; id++) {
            pending.mark("orders", "", String.valueOf(id));
        }
        CountDownLatch refreshing = new CountDownLatch(1);
        AtomicInteger refreshed = new AtomicInteger();
        RefreshWorker worker = worker(pending, () -> {
            refreshing.countDown();
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            refreshed.incrementAndGet();
        });
        worker.start();
        assertThat(refreshing.await(20, TimeUnit.SECONDS)).isTrue();

        worker.stop();

        assertThat(refreshed).as("finished before stop returned").hasValue(1);
        assertThat(pending.count("orders")).isEqualTo(4);
        assertThat(worker(pending, refreshed::incrementAndGet).drain()).as("another instance takes the rest at once").isEqualTo(4);
    }

    private static RefreshWorker worker(PendingRefreshes pending, Runnable refresh) {
        Projection projection = new Projection() {

            @Override
            public String name() {
                return "orders";
            }

            @Override
            public void refresh(String id) {
                refresh.run();
            }
        };
        return new RefreshWorker(List.of(projection), pending, 10, Duration.ofMinutes(1), Duration.ofMinutes(1), Duration.ofHours(1),
                Duration.ofHours(1));
    }
}
