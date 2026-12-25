package com.ddk.core.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@Timeout(30)
@DisplayName("后台定时任务")
class BackgroundTaskTest {

    private static final Duration NEVER = Duration.ofHours(1);

    @Test
    @DisplayName("一轮抛出异常或 Error 后，下一轮照常执行")
    void keepsRunningAfterAFailedRound() throws InterruptedException {
        AtomicInteger rounds = new AtomicInteger();
        CountDownLatch third = new CountDownLatch(3);
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        BackgroundTask task = new BackgroundTask("test", () -> {
            int round = rounds.incrementAndGet();
            third.countDown();
            if (round == 1) {
                throw new IllegalStateException("first");
            }
            if (round == 2) {
                throw new NoClassDefFoundError("second");
            }
        }, failures::add);

        task.start(Duration.ZERO, Duration.ofMillis(10));
        try {
            assertThat(third.await(20, TimeUnit.SECONDS)).isTrue();
            assertThat(failures).extracting(Throwable::getMessage).containsExactly("first", "second");
        } finally {
            task.stop(true);
        }
    }

    @Test
    @DisplayName("只在运行期间接受额外的一轮，用守护线程执行；停止后可以再次启动")
    void runsAnExtraRoundOnlyWhileRunning() throws InterruptedException {
        AtomicReference<Thread> thread = new AtomicReference<>();
        CountDownLatch rounds = new CountDownLatch(2);
        BackgroundTask task = new BackgroundTask("test", () -> {
            thread.set(Thread.currentThread());
            rounds.countDown();
        }, e -> { });
        assertThat(task.runSoon()).as("not started").isFalse();

        task.start(NEVER, NEVER);
        task.start(Duration.ZERO, Duration.ofMillis(1));
        assertThat(task.isRunning()).isTrue();
        assertThat(task.runSoon()).isTrue();
        task.stop(false);
        assertThat(task.isRunning()).isFalse();
        assertThat(task.runSoon()).as("stopped").isFalse();

        task.start(NEVER, NEVER);
        assertThat(task.runSoon()).isTrue();
        assertThat(rounds.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(thread.get().getName()).isEqualTo("test");
        assertThat(thread.get().isDaemon()).isTrue();
        task.stop(false);
    }

    @Test
    @DisplayName("停止时按要求中断正在执行的一轮，或者让它执行完")
    void interruptsTheCurrentRoundOnlyWhenAsked() throws InterruptedException {
        assertThat(interruptedByStop(true)).isTrue();
        assertThat(interruptedByStop(false)).isFalse();
    }

    @Test
    @DisplayName("停止并等待：在时限内等到那一轮结束；到时间没有结束时返回 false，不中断它")
    void waitsForTheCurrentRoundUpToALimit() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        BackgroundTask task = new BackgroundTask("test", () -> {
            started.countDown();
            try {
                release.await();
                finished.incrementAndGet();
            } catch (InterruptedException e) {
                finished.set(-1);
            }
        }, e -> { });
        assertThat(task.stopAndWait(Duration.ofSeconds(1))).as("not started").isTrue();

        task.start(Duration.ZERO, NEVER);
        started.await();
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            release.countDown();
        });
        assertThat(task.stopAndWait(Duration.ofSeconds(20))).isTrue();
        assertThat(finished).hasValue(1);

        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch end = new CountDownLatch(1);
        AtomicInteger interrupts = new AtomicInteger();
        BackgroundTask slow = new BackgroundTask("slow", () -> {
            blocked.countDown();
            try {
                end.await();
            } catch (InterruptedException e) {
                interrupts.incrementAndGet();
            }
        }, e -> { });
        slow.start(Duration.ZERO, NEVER);
        blocked.await();
        assertThat(slow.stopAndWait(Duration.ofMillis(50))).isFalse();
        assertThat(slow.isRunning()).isFalse();
        end.countDown();
        assertThat(interrupts).hasValue(0);
    }

    private static boolean interruptedByStop(boolean interrupt) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        AtomicInteger interrupts = new AtomicInteger();
        BackgroundTask task = new BackgroundTask("test", () -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                interrupts.incrementAndGet();
            }
            ended.countDown();
        }, e -> { });
        task.start(Duration.ZERO, NEVER);
        started.await();
        task.stop(interrupt);
        if (!interrupt) {
            release.countDown();
        }
        assertThat(ended.await(20, TimeUnit.SECONDS)).isTrue();
        return interrupts.get() > 0;
    }
}
