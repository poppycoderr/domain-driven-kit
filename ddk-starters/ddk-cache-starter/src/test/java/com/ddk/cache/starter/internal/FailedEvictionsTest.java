package com.ddk.cache.starter.internal;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FailedEvictionsTest {

    private final List<String> calls = new ArrayList<>();

    private final FailedEvictions evictions = new FailedEvictions();

    @Test
    void aKeyThatFailsAgainDuringTheRetryStaysPending() {
        evictions.add("1");

        evictions.retry(target(() -> evictions.add("1")));
        assertThat(evictions.contains("1")).isTrue();

        evictions.retry(target(() -> { }));
        assertThat(evictions.isEmpty()).isTrue();
        assertThat(calls).containsExactly("evict 1", "evict 1");
    }

    @Test
    void tooManyKeysBecomeOneClear() {
        for (int i = 0; i <= FailedEvictions.MAX_KEYS; i++) {
            evictions.add("key-" + i);
        }
        assertThat(evictions.contains("any other key")).isTrue();

        evictions.retry(target(() -> { }));
        assertThat(calls).containsExactly("clear");
        assertThat(evictions.isEmpty()).isTrue();
    }

    private FailedEvictions.Target target(Runnable during) {
        return new FailedEvictions.Target() {

            @Override
            public void evict(String key) {
                calls.add("evict " + key);
                during.run();
            }

            @Override
            public void clear() {
                calls.add("clear");
            }
        };
    }
}
