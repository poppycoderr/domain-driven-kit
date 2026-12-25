package com.ddk.cache.starter.support;

import com.ddk.cache.starter.internal.FailedEvictions;
import com.ddk.cache.starter.invalidation.CacheInvalidationPublisher;
import com.ddk.cache.starter.metrics.CacheMetrics;
import com.ddk.cache.starter.metrics.CacheMetrics.AccessResult;
import org.jspecify.annotations.Nullable;
import org.springframework.cache.Cache;
import org.springframework.cache.support.AbstractValueAdaptingCache;
import org.springframework.core.convert.ConversionService;

import java.time.Duration;
import java.util.concurrent.Callable;

/**
 * 两级缓存：L1 是进程内的 Caffeine，L2 是共享的 Redis。
 *
 * <h2>为什么在 Cache 层而不是 CacheManager 层实现</h2>
 * {@code CompositeCacheManager} 按名字路由：第一个能答出这个缓存名的 manager 就拿走整个请求，
 * 而 Caffeine 对任何名字都答得出，Redis 永远收不到请求。
 * 分层查找只能发生在单个 {@link Cache} 实例内部。
 *
 * <h2>读写顺序</h2>
 * <ul>
 *     <li>读：L1 → L2 → 回填 L1</li>
 *     <li>写：先 L2 后 L1。反过来的话 L2 写失败会留下只有本实例看得到的值</li>
 *     <li>写和失效之后广播，让其他实例清掉各自 L1 里的旧值</li>
 * </ul>
 *
 * <h2>Redis 故障</h2>
 * L2 的任何异常都被当作未命中处理并记录指标，不向业务抛出：缓存是优化手段，不该成为可用性单点。
 * 启用了 L1 的缓存在故障期间继续由 L1 提供服务。
 * <p>
 * 没能写进或删掉 L2 的条目，在 L2 里还是旧值。本实例记下它们，不再从 L2 读，并由 {@link #retryFailedEvictions} 补删。
 * 记录只在内存里：补删成功之前进程退出，旧值会留到 L2 的过期时间。
 *
 * <h2>key</h2>
 * L1 和 L2 统一使用转换后的字符串 key。失效广播只能传字符串，
 * 如果 L1 用原始对象做 key，收到 {@code "42"} 时清不掉以 {@code 42L} 存进去的条目。
 * 按租户区分的缓存在转换后的 key 前加 {@code @<租户>:}，L1、L2 和失效广播用的都是加了租户的 key；
 * {@link #clear()} 清的是所有租户的条目。
 *
 * @author Elijah Du
 */
public class TwoLevelCache extends AbstractValueAdaptingCache {

    private final String name;

    private final LocalLevel local;

    private final RemoteLevel remote;

    private final ConversionService conversionService;

    private final CacheMetrics metrics;

    private final boolean tenantScoped;

    /**
     * 让其他实例清掉各自的 L1。没有启用 L1 时不广播，没有人需要清。
     */
    private final FailedEvictions.Target otherInstances;

    public TwoLevelCache(CacheSettings settings,
                         boolean allowNullValues,
                         Duration nullValueTtl,
                         @Nullable Cache remote,
                         ConversionService conversionService,
                         CacheInvalidationPublisher publisher,
                         CacheMetrics metrics) {
        this(settings, allowNullValues, nullValueTtl, remote, conversionService, publisher, metrics, false);
    }

    /**
     * @param tenantScoped 是否按 {@code OperatorContext} 里的租户区分条目；为 true 时没有租户的调用直接失败
     */
    public TwoLevelCache(CacheSettings settings,
                         boolean allowNullValues,
                         Duration nullValueTtl,
                         @Nullable Cache remote,
                         ConversionService conversionService,
                         CacheInvalidationPublisher publisher,
                         CacheMetrics metrics,
                         boolean tenantScoped) {
        super(allowNullValues);
        this.name = settings.name();
        this.tenantScoped = tenantScoped;
        this.conversionService = conversionService;
        this.metrics = metrics;
        this.remote = new RemoteLevel(name, remote, allowNullValues, metrics);
        // 没有 L2 时强制启用 L1，否则缓存什么也不做
        this.local = settings.localEnabled() || remote == null ? new LocalLevel.InMemory(settings, nullValueTtl) : new LocalLevel.Disabled();
        this.otherInstances = new Broadcast(publisher);
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getNativeCache() {
        return this;
    }

    public boolean hasLocal() {
        return local.enabled();
    }

    public boolean hasRemote() {
        return remote.available();
    }

    public boolean isTenantScoped() {
        return tenantScoped;
    }

    @Override
    protected @Nullable Object lookup(Object key) {
        return lookupKey(toCacheKey(key));
    }

    private @Nullable Object lookupKey(String cacheKey) {
        Object value = local.get(cacheKey);
        if (value != null) {
            metrics.access(name, AccessResult.L1_HIT);
            return value;
        }
        value = remote.get(cacheKey);
        if (value != null) {
            metrics.access(name, AccessResult.L2_HIT);
            local.put(cacheKey, value);
            return value;
        }
        metrics.access(name, AccessResult.MISS);
        return null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> @Nullable T get(Object key, Callable<T> valueLoader) {
        String cacheKey = toCacheKey(key);
        Object stored = lookupKey(cacheKey);
        if (stored == null) {
            stored = local.getOrLoad(cacheKey, k -> load(k, key, valueLoader));
        }
        return (T) fromStoreValue(stored);
    }

    private Object load(String cacheKey, Object originalKey, Callable<?> valueLoader) {
        // 等待期间别的线程或别的实例可能已经写入 L2
        Object existing = remote.get(cacheKey);
        if (existing != null) {
            return existing;
        }
        Object value;
        try {
            value = valueLoader.call();
        } catch (Exception e) {
            throw new ValueRetrievalException(originalKey, valueLoader, e);
        }
        Object storeValue = toStoreValue(value);
        remote.fill(cacheKey, value);
        return storeValue;
    }

    @Override
    public void put(Object key, @Nullable Object value) {
        String cacheKey = toCacheKey(key);
        Object storeValue = toStoreValue(value);
        remote.put(cacheKey, value);
        local.put(cacheKey, storeValue);
        otherInstances.evict(cacheKey);
    }

    @Override
    public void evict(Object key) {
        String cacheKey = toCacheKey(key);
        remote.evict(cacheKey);
        local.evict(cacheKey);
        otherInstances.evict(cacheKey);
    }

    @Override
    public void clear() {
        remote.clear();
        local.clear();
        otherInstances.clear();
    }

    /**
     * 补删之前没能从 L2 删掉的条目，并再广播一次：其他实例可能在这期间把旧值从 L2 读回了 L1。由自动配置定时调用。
     *
     * @return 没有留下需要补删的条目时为 true
     */
    public boolean retryFailedEvictions() {
        return remote.retryFailedEvictions(otherInstances);
    }

    /**
     * 收到其他实例的失效广播时调用：只清 L1，不再广播。
     */
    public void evictLocal(String cacheKey) {
        local.evict(cacheKey);
    }

    public void clearLocal() {
        local.clear();
    }

    /**
     * 只查 L1，不触发 L2 与指标。供测试和诊断使用。
     */
    public @Nullable Object peekLocal(Object key) {
        return local.enabled() ? local.get(toCacheKey(key)) : null;
    }

    String toCacheKey(Object key) {
        String converted = convert(key);
        return tenantScoped ? TenantKeys.prefix(name) + converted : converted;
    }

    private String convert(Object key) {
        if (key instanceof String s) {
            return s;
        }
        if (conversionService.canConvert(key.getClass(), String.class)) {
            String converted = conversionService.convert(key, String.class);
            if (converted != null) {
                return converted;
            }
        }
        return key.toString();
    }

    private final class Broadcast implements FailedEvictions.Target {

        private final CacheInvalidationPublisher publisher;

        private Broadcast(CacheInvalidationPublisher publisher) {
            this.publisher = publisher;
        }

        @Override
        public void evict(String cacheKey) {
            if (local.enabled()) {
                publisher.publishEvict(name, cacheKey);
            }
        }

        @Override
        public void clear() {
            if (local.enabled()) {
                publisher.publishClear(name);
            }
        }
    }
}
