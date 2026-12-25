package com.ddk.core.internal;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 用一个守护线程按固定间隔反复执行同一件事，上一轮结束之后才开始计下一轮的间隔。
 * <p>
 * {@link ScheduledExecutorService} 的定时任务抛出任何异常后就不再被调度。这里捕获每一轮的异常，{@link Error} 也不例外，
 * 交给 {@code onFailure} 记录，下一轮照常执行。
 */
public final class BackgroundTask {

    private final String threadName;

    private final Runnable round;

    private final Consumer<Throwable> onFailure;

    private volatile @Nullable ScheduledExecutorService executor;

    public BackgroundTask(String threadName, Runnable round, Consumer<Throwable> onFailure) {
        this.threadName = threadName;
        this.round = round;
        this.onFailure = onFailure;
    }

    /**
     * 已经在运行时什么也不做；停止之后可以再次启动。
     */
    public synchronized void start(Duration firstDelay, Duration interval) {
        if (executor != null) {
            return;
        }
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::runSafely, firstDelay.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
        executor = scheduler;
    }

    /**
     * 在同一个线程上尽快多执行一轮，不影响定时的轮次。
     *
     * @return 没有在运行时为 false
     */
    public boolean runSoon() {
        ScheduledExecutorService scheduler = executor;
        if (scheduler == null) {
            return false;
        }
        try {
            scheduler.execute(this::runSafely);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    /**
     * 不再开始新的定时轮次，不等待正在执行的那一轮。
     *
     * @param interrupt 是否中断正在执行的那一轮
     */
    public synchronized void stop(boolean interrupt) {
        ScheduledExecutorService scheduler = executor;
        if (scheduler == null) {
            return;
        }
        executor = null;
        if (interrupt) {
            scheduler.shutdownNow();
        } else {
            scheduler.shutdown();
        }
    }

    /**
     * 不再开始新的定时轮次，并等待正在执行的那一轮结束。
     *
     * @return 到时间仍没有结束，或者等待时被中断，为 false；那一轮继续执行，不会被中断
     */
    public boolean stopAndWait(Duration atMost) {
        ScheduledExecutorService scheduler = executor;
        stop(false);
        if (scheduler == null) {
            return true;
        }
        try {
            return scheduler.awaitTermination(atMost.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public boolean isRunning() {
        return executor != null;
    }

    private void runSafely() {
        try {
            round.run();
        } catch (Throwable e) {
            onFailure.accept(e);
        }
    }
}
