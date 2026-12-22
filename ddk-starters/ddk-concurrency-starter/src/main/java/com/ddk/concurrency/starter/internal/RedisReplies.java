package com.ddk.concurrency.starter.internal;

import org.jspecify.annotations.Nullable;
import org.redisson.api.RFuture;
import org.redisson.client.RedisException;

import java.util.concurrent.CompletionException;

/**
 * 等待 Redis 的回应，不受线程中断影响，中断标志保留。
 * <p>
 * Redisson 的同步方法在带中断标志的线程上会立即抛出 {@link RedisException}，而命令可能已经发出并且生效：
 * 锁释放不掉，登记撤销不了。释放、登记这类命令必须知道结果，等待时间由 Redisson 的命令超时限定。
 */
public final class RedisReplies {

    private RedisReplies() {
    }

    public static <T extends @Nullable Object> T await(RFuture<T> reply) {
        try {
            return reply.toCompletableFuture().join();
        } catch (CompletionException e) {
            throw failure(e.getCause() == null ? e : e.getCause());
        }
    }

    public static RuntimeException failure(Throwable cause) {
        return cause instanceof RuntimeException failure ? failure : new RedisException(cause);
    }
}
