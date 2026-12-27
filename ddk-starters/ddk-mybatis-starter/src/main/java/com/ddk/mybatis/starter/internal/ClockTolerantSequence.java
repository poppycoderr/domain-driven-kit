package com.ddk.mybatis.starter.internal;

import com.baomidou.mybatisplus.core.toolkit.Sequence;
import org.jspecify.annotations.Nullable;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 容忍小幅时钟回拨的雪花序列。
 * <p>
 * 位布局和机器标识的推导都来自 MyBatis-Plus。它在时钟回拨超过 5 毫秒时拒绝发号，NTP 校时就能让一段时间里的插入全部失败；
 * 这里在回拨不到 2 秒时沿用见过的最大时间，等时钟追上，更大的回拨仍然拒绝。
 * <p>
 * 同一个 JVM 里标识相同的序列只有一个：两个应用上下文各用一个，会在同一毫秒生成相同的 ID。
 */
public class ClockTolerantSequence extends Sequence {

    private static final long TOLERATED_MILLIS = 2_000;

    private static final Map<String, Sequence> SHARED = new ConcurrentHashMap<>();

    private final LongSupplier clock;

    /**
     * 只在 {@link #nextId()} 的锁里读写
     */
    private long latest = Long.MIN_VALUE;

    private ClockTolerantSequence() {
        super((InetAddress) null);
        this.clock = System::currentTimeMillis;
    }

    ClockTolerantSequence(long workerId, long datacenterId, LongSupplier clock) {
        super(workerId, datacenterId);
        this.clock = clock;
    }

    /**
     * 机器号与数据中心号有一个没有给出时，两个都按本机推导
     */
    public static Sequence shared(@Nullable Long workerId, @Nullable Long datacenterId) {
        if (workerId == null || datacenterId == null) {
            return SHARED.computeIfAbsent("derived", key -> new ClockTolerantSequence());
        }
        return SHARED.computeIfAbsent(workerId + "-" + datacenterId,
                key -> new ClockTolerantSequence(workerId, datacenterId, System::currentTimeMillis));
    }

    @Override
    protected long timeGen() {
        long now = clock.getAsLong();
        if (now < latest && latest - now < TOLERATED_MILLIS) {
            return latest;
        }
        latest = Math.max(latest, now);
        return now;
    }
}
