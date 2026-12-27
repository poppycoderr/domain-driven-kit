package com.ddk.mybatis.starter.internal;

import com.baomidou.mybatisplus.core.toolkit.Sequence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("容忍时钟回拨的雪花序列")
class ClockTolerantSequenceTest {

    private static final long NOW = 1_800_000_000_000L;

    private final AtomicLong clock = new AtomicLong(NOW);

    private final Sequence sequence = new ClockTolerantSequence(3, 5, clock::get);

    @Test
    @DisplayName("时钟回拨不到 2 秒时照常发号，ID 仍然递增且不重复")
    void keepsGeneratingWhenTheClockStepsBack() {
        long previous = sequence.nextId();
        Set<Long> ids = new HashSet<>(Set.of(previous));

        for (long step : new long[]{-1_999, -1_000, -6, -1, 0, 1, 500}) {
            clock.set(NOW + step);
            for (int i = 0; i < 100; i++) {
                long id = sequence.nextId();
                assertThat(id).isGreaterThan(previous);
                assertThat(ids.add(id)).isTrue();
                previous = id;
            }
        }
        assertThat(Sequence.parseIdTimestamp(previous)).isEqualTo(NOW + 500);
    }

    @Test
    @DisplayName("回拨达到 2 秒时拒绝发号，时钟恢复后继续")
    void refusesWhenTheClockIsFarBehind() {
        long before = sequence.nextId();

        clock.set(NOW - 2_000);
        assertThatThrownBy(sequence::nextId).hasMessageContaining("Clock moved backwards");

        clock.set(NOW + 1);
        assertThat(sequence.nextId()).isGreaterThan(before);
    }

    @Test
    @DisplayName("位布局与 1.3 相同：41 位时间、5 位数据中心、5 位机器号、12 位序号")
    void keepsTheLayoutOfEarlierReleases() {
        long id = sequence.nextId();

        assertThat(id >> 22).isEqualTo(NOW - 1_288_834_974_657L);
        assertThat((id >> 17) & 0x1F).isEqualTo(5);
        assertThat((id >> 12) & 0x1F).isEqualTo(3);
    }

    @Test
    @DisplayName("同一个 JVM 里标识相同的序列是同一个，两个应用上下文不会生成相同的 ID")
    void sharesTheSequenceOfAnIdentity() {
        assertThat(ClockTolerantSequence.shared(7L, 9L)).isSameAs(ClockTolerantSequence.shared(7L, 9L))
                .isNotSameAs(ClockTolerantSequence.shared(9L, 7L));
        assertThat(ClockTolerantSequence.shared(null, 9L)).isSameAs(ClockTolerantSequence.shared(null, null));
    }
}
