package com.ddk.cache.starter.support;

import com.ddk.cache.starter.internal.FailedEvictions;
import com.ddk.cache.starter.metrics.CacheMetrics;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.support.NoOpCache;
import org.springframework.cache.support.NullValue;

/**
 * 共享的二级缓存，异常不会从这里出去：读失败算未命中，写和删失败记指标和日志。
 * <p>
 * 没能写进或删掉的条目在 Redis 里还是旧值，这里记下它们，补删成功之前不再读。没有 Redis 时底下是 {@link NoOpCache}。
 */
final class RemoteLevel {

    private static final Logger log = LoggerFactory.getLogger(RemoteLevel.class);

    private final String name;

    private final Cache cache;

    private final boolean available;

    private final boolean allowNullValues;

    private final CacheMetrics metrics;

    private final FailedEvictions failedEvictions = new FailedEvictions();

    RemoteLevel(String name, @Nullable Cache cache, boolean allowNullValues, CacheMetrics metrics) {
        this.name = name;
        this.cache = cache == null ? new NoOpCache(name) : cache;
        this.available = cache != null;
        this.allowNullValues = allowNullValues;
        this.metrics = metrics;
    }

    boolean available() {
        return available;
    }

    /**
     * @return store value，未命中时为 {@code null}
     */
    @Nullable Object get(String key) {
        if (failedEvictions.contains(key)) {
            return null;
        }
        try {
            Cache.ValueWrapper wrapper = cache.get(key);
            if (wrapper == null) {
                return null;
            }
            Object value = wrapper.get();
            return value == null && allowNullValues ? NullValue.INSTANCE : value;
        } catch (RuntimeException e) {
            failed("get", e);
            return null;
        }
    }

    /**
     * 写入调用方更新的值。写不进去时旧值还在，记下来等补删。
     */
    void put(String key, @Nullable Object value) {
        if (!store(key, value)) {
            failedEvictions.add(key);
        }
    }

    /**
     * 填入刚从数据源读出的值。写不进去也不会留下旧值：能走到这里说明没有可读的条目。
     */
    void fill(String key, @Nullable Object value) {
        store(key, value);
    }

    private boolean store(String key, @Nullable Object value) {
        try {
            cache.put(key, value);
            return true;
        } catch (RuntimeException e) {
            failed("put", e);
            return false;
        }
    }

    void evict(String key) {
        try {
            cache.evict(key);
        } catch (RuntimeException e) {
            failedEvictions.add(key);
            failed("evict", e);
        }
    }

    void clear() {
        try {
            cache.clear();
        } catch (RuntimeException e) {
            failedEvictions.addAll();
            failed("clear", e);
        }
    }

    /**
     * 补删之前没能删掉的条目，每补上一个就通知 {@code announcement}。
     *
     * @return 没有留下需要补删的条目时为 true
     */
    boolean retryFailedEvictions(FailedEvictions.Target announcement) {
        if (failedEvictions.isEmpty()) {
            return true;
        }
        try {
            failedEvictions.retry(new FailedEvictions.Target() {

                @Override
                public void evict(String key) {
                    cache.evict(key);
                    announcement.evict(key);
                }

                @Override
                public void clear() {
                    cache.clear();
                    announcement.clear();
                }
            });
        } catch (RuntimeException e) {
            log.debug("L2 cache [{}] is still unreachable, evictions stay pending", name, e);
            return false;
        }
        log.info("L2 cache [{}] is reachable again; the evictions that failed meanwhile were made up for", name);
        return failedEvictions.isEmpty();
    }

    private void failed(String operation, RuntimeException e) {
        metrics.remoteError(name, operation);
        log.warn("L2 cache [{}] {} failed, falling back: {}", name, operation, e.toString());
    }
}
