package com.ddk.cache.starter.support;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import org.jspecify.annotations.Nullable;
import org.springframework.cache.support.NullValue;

import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * 进程内的一级缓存，存的是 store value：空值已经换成 {@link NullValue}。
 * <p>
 * 关闭一级时用 {@link Disabled}，它什么都不存，{@link TwoLevelCache} 因此不用在每一步判断有没有一级。
 */
sealed interface LocalLevel {

    boolean enabled();

    @Nullable Object get(String key);

    /**
     * 没有值时计算并返回，同一个进程里不会同时计算同一个 key。
     */
    Object getOrLoad(String key, Function<String, Object> loader);

    void put(String key, Object value);

    void evict(String key);

    void clear();

    /**
     * 用 Caffeine 存放，空值按较短的时间过期。
     */
    final class InMemory implements LocalLevel {

        private final Cache<String, Object> cache;

        InMemory(CacheSettings settings, Duration nullValueTtl) {
            this.cache = Caffeine.newBuilder()
                    .maximumSize(settings.localMaximumSize())
                    .expireAfter(new ExpiryByValue(settings.localTtl(), nullValueTtl))
                    .build();
        }

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public @Nullable Object get(String key) {
            return cache.getIfPresent(key);
        }

        /**
         * Caffeine 对同一个 key 的计算是串行的，其余线程等待并复用结果。
         */
        @Override
        public Object getOrLoad(String key, Function<String, Object> loader) {
            return cache.get(key, loader);
        }

        @Override
        public void put(String key, Object value) {
            cache.put(key, value);
        }

        @Override
        public void evict(String key) {
            cache.invalidate(key);
        }

        @Override
        public void clear() {
            cache.invalidateAll();
        }
    }

    /**
     * 没有一级。计算仍然互斥，与 Spring 的 RedisCache 一致：整个缓存共用一把锁。
     */
    final class Disabled implements LocalLevel {

        private final ReentrantLock loading = new ReentrantLock();

        @Override
        public boolean enabled() {
            return false;
        }

        @Override
        public @Nullable Object get(String key) {
            return null;
        }

        @Override
        public Object getOrLoad(String key, Function<String, Object> loader) {
            loading.lock();
            try {
                return loader.apply(key);
            } finally {
                loading.unlock();
            }
        }

        @Override
        public void put(String key, Object value) {
        }

        @Override
        public void evict(String key) {
        }

        @Override
        public void clear() {
        }
    }

    /**
     * 写入后按固定时长过期，读取不续期。
     */
    final class ExpiryByValue implements Expiry<String, Object> {

        private final long ttl;

        private final long nullTtl;

        ExpiryByValue(Duration ttl, Duration nullValueTtl) {
            this.ttl = ttl.toNanos();
            this.nullTtl = Math.min(this.ttl, nullValueTtl.toNanos());
        }

        @Override
        public long expireAfterCreate(String key, Object value, long currentTime) {
            return value instanceof NullValue ? nullTtl : ttl;
        }

        @Override
        public long expireAfterUpdate(String key, Object value, long currentTime, long currentDuration) {
            return expireAfterCreate(key, value, currentTime);
        }

        @Override
        public long expireAfterRead(String key, Object value, long currentTime, long currentDuration) {
            return currentDuration;
        }
    }
}
