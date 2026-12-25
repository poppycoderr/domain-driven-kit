package com.ddk.cache.starter.internal;

import com.ddk.cache.starter.support.DdkCacheManager;
import com.ddk.cache.starter.support.TwoLevelCache;
import com.ddk.core.internal.BackgroundTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;

/**
 * 每秒检查一次各个缓存有没有需要补删的条目。没有时只看内存里的集合，不访问 Redis。
 */
public class EvictionRetry implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(EvictionRetry.class);

    private static final Duration INTERVAL = Duration.ofSeconds(1);

    private final DdkCacheManager cacheManager;

    private final BackgroundTask task = new BackgroundTask("ddk-cache-eviction-retry", this::retry,
            e -> log.warn("Could not make up for failed cache evictions, will try again", e));

    public EvictionRetry(DdkCacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    private void retry() {
        for (String name : cacheManager.getCacheNames()) {
            cacheManager.findCache(name).ifPresent(TwoLevelCache::retryFailedEvictions);
        }
    }

    @Override
    public void start() {
        if (cacheManager.isRemoteAvailable()) {
            task.start(INTERVAL, INTERVAL);
        }
    }

    @Override
    public void stop() {
        task.stop(false);
    }

    @Override
    public boolean isRunning() {
        return task.isRunning();
    }
}
