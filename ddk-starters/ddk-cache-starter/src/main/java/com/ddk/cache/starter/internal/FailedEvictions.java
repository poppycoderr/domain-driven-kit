package com.ddk.cache.starter.internal;

import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 一个缓存里没能从 L2 删掉的条目。它们在 L2 里还是旧值，补删成功之前不能再读。
 * <p>
 * 每次失败都换一个新的记号，补删成功后只移除自己看到的那个：补删期间同一个 key 又失败了一次，记录会留下来再补一次。
 * 记下的 key 超过 {@value #MAX_KEYS} 个时改为清空整个缓存，内存占用不会随着 Redis 停机的时间增长。
 */
public final class FailedEvictions {

    static final int MAX_KEYS = 10_000;

    private final Map<String, Object> keys = new ConcurrentHashMap<>();

    private final AtomicReference<@Nullable Object> all = new AtomicReference<>();

    public void add(String key) {
        if (keys.size() >= MAX_KEYS && !keys.containsKey(key)) {
            addAll();
        } else {
            keys.put(key, new Object());
        }
    }

    public void addAll() {
        all.set(new Object());
        keys.clear();
    }

    public void remove(String key) {
        keys.remove(key);
    }

    public boolean contains(String key) {
        return all.get() != null || keys.containsKey(key);
    }

    public boolean isEmpty() {
        return all.get() == null && keys.isEmpty();
    }

    /**
     * 补删全部记录，遇到第一次失败就停下，剩下的留给下一次。
     *
     * @throws RuntimeException {@code target} 抛出的异常
     */
    public void retry(Target target) {
        Object everything = all.get();
        if (everything != null) {
            target.clear();
            all.compareAndSet(everything, null);
        }
        for (Map.Entry<String, Object> entry : keys.entrySet()) {
            Object mark = entry.getValue();
            target.evict(entry.getKey());
            keys.remove(entry.getKey(), mark);
        }
    }

    public interface Target {

        void evict(String key);

        void clear();
    }
}
