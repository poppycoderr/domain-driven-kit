# DDK Concurrency Starter

Concurrency control keyed by domain concepts, on Redisson: one operation at a time per aggregate instance, one execution per client request, and a call budget per user or tenant.

```text
@RateLimit         take one permit for the key             none left → RateLimitedException (429)
  @Idempotent        register the request (SET NX + TTL)   duplicate → DuplicateRequestException (409)
    @AggregateLock     acquire ddk:lock:<type>:<id>        not acquired in time → AggregateBusyException (409)
      @Transactional     load → change → save → commit
    release the lock                                       after the commit, so the next operation loads committed state
on failure: release the lock, remove the request registration
```

## In 30 seconds

1. Add the dependency and point Spring Boot at Redis:

   ```xml
   <dependency>
       <groupId>com.domaindrivenkit</groupId>
       <artifactId>ddk-concurrency-starter</artifactId>
   </dependency>
   ```

   ```yaml
   spring:
     data:
       redis:
         host: localhost
         port: 6379
   ```

2. Annotate an application service method with `@AggregateLock(type = "order", id = "#command.orderId()")`.
3. Check it: call it twice at the same time for the same order while the first call takes longer than `ddk.concurrency.lock.wait-time` (3s by default). One call runs; with `ddk-web-starter` the other gets `409 AGGREGATE_BUSY`.

## Usage

```xml
<dependency>
    <groupId>com.domaindrivenkit</groupId>
    <artifactId>ddk-concurrency-starter</artifactId>
</dependency>
```

```java
@Transactional
@AggregateLock(type = "order", id = "#command.orderId()")
@Idempotent(key = "#command.requestId()")
public OrderResponse pay(PayOrderCommand command) {
    Order order = orders.findById(command.orderId()).orElseThrow(...);
    order.pay();
    orders.update(order);
    return OrderResponse.from(order);
}
```

The starter uses the application's `RedissonClient` when there is one. Otherwise it creates a single-server client from Spring Boot's Redis connection details (`spring.data.redis.*`). For Sentinel, Cluster or custom TLS, declare your own `RedissonClient`. It depends on Redisson's core client only, not on Redisson's Spring Boot starter, so your existing Spring Data Redis connection factory is left alone.

If no `RedissonClient` is available, calling an annotated method fails with an `IllegalStateException` instead of running without the lock.

## Aggregate locks

| Aspect | Behavior |
|---|---|
| Lock name | `<key-prefix>lock:<type>:<id>`. `id` is a SpEL expression over the method parameters; a typed identifier contributes its raw value |
| Waiting | `waitTime` on the annotation, or `ddk.concurrency.lock.wait-time`. When the lock is not acquired in time, `AggregateBusyException` (`AGGREGATE_BUSY`) is thrown and the web starter answers 409. A thread interrupted while it waits, for example during shutdown or when its task is cancelled, gets `CancellationException` instead, with its interrupt flag kept: a cancelled operation is not a conflict to retry. The web starter answers it with 503 and `REQUEST_CANCELLED` |
| Holding | Without a lease time, Redisson's watchdog renews the lock until the method returns. With `leaseTime`, the lock expires on its own, and a warning is logged if the method outlives it |
| Transactions | The lock wraps the transaction of the annotated method: acquired before it begins, released after it commits or rolls back. A test checks that the lock is still held in `afterCommit` |
| Reentrancy | The same thread can take the same lock again |

### Interrupted operations

A request that is cancelled interrupts its thread, and Redisson's blocking calls then fail at once, although Redis may already have carried out the command. The starter waits for Redis's answer regardless of the interrupt, so nothing stays behind:

- **While acquiring**, the caller gets `CancellationException` right away. If Redis grants the lock after that, it is released immediately.
- **When the operation ends** with the interrupt flag set, the lock is released, the result or exception is unchanged, and the flag is kept. The registration of a failed `@Idempotent` request is removed in the same way, so the client can retry.

DDK 1.3.0 and earlier leave the lock in Redis in both cases, renewed until the application stops, and leave the registration until its TTL. There, set a lease time.

### When Redis is down

A guarded method does not run without its guard: the call fails with Redisson's `RedisException`, and the web starter answers 500 `SYSTEM_ERROR`. How long that takes depends on Redisson's retries, not on `spring.data.redis.timeout`, which DDK's client does not read. Measured on one `tryLock`:

| Client settings | Redis stopped | Redis hangs |
|---|---|---|
| Redisson's defaults, which DDK uses: 4 retries, 3 s timeout | 5.1 s | 3.0 s |
| `retryAttempts` 1 | 0.6 s | 3.0 s |
| `timeout` 500 ms | 5.9 s | 0.5 s |

The defaults ride out a short Redis restart. To fail sooner instead, declare your own client; DDK then uses it:

```java
@Bean(destroyMethod = "shutdown")
RedissonClient redissonClient(DataRedisConnectionDetails details) {
    DataRedisConnectionDetails.Standalone redis = details.getStandalone();
    Config config = new Config();
    config.useSingleServer()
            .setAddress("redis://" + redis.getHost() + ":" + redis.getPort())
            .setDatabase(redis.getDatabase())
            .setUsername(details.getUsername())
            .setPassword(details.getPassword())
            .setRetryAttempts(1)
            .setTimeout(1000);
    return Redisson.create(config);
}
```

To answer 503 instead of 500, add the case to your own exception handler. DDK keeps 500 in 1.x, because error codes and their statuses are part of the [compatibility contract](../../docs/COMPATIBILITY.md):

```java
@RestControllerAdvice
public class ApiExceptionHandler extends BaseExceptionHandler {

    @ExceptionHandler(RedisException.class)
    public ResponseEntity<ApiResponse<Void>> handleRedisDown(RedisException e) {
        log.error("Redis is unavailable", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.ofFail(ApiError.SERVICE_UNAVAILABLE));
    }
}
```

`ApiError` is an `ErrorCode` enum of your own. If you use `ddk.web.not-found-as-404`, pass it on in the constructor: `super(true)`.

### Redisson 4.8 and 4.9

DDK 1.x stays on Redisson 4.8, because 4.9 moved a public type (`DeduplicationMode`) to another package, and DDK 1.x takes no library update that makes applications change their code.

Redisson 4.9 fixes one watchdog defect that affects locks without a lease time: when a thread releases a lock and takes the same one again while a renewal is running, 4.8 can stop renewing the new hold, and the lock expires while the method still runs. A lease time (`leaseTime`, or `ddk.concurrency.lock.lease-time`) longer than the slowest operation avoids it, because the watchdog is not used. Or declare Redisson 4.9 as a direct dependency of your application; DDK's tests pass with 4.9.0:

```xml
<dependency>
    <groupId>org.redisson</groupId>
    <artifactId>redisson</artifactId>
    <version>4.9.0</version>
</dependency>
```

### Optimistic locking and transactions

Optimistic locking stays in place. It guarantees that two writers never overwrite each other; the aggregate lock makes them queue, so the second one does not do its work only to have it rejected at commit.

The lock only wraps the transaction when the annotated method starts it. If the caller is already inside a transaction, the lock would be released before that outer transaction commits, and the next holder would read data from before the commit. DDK refuses to take a lock in that position:

```text
IllegalStateException: Lock [ddk:lock:order:42] is being acquired inside a transaction and would be released before the commit:
acquire the lock first and start the transaction inside it
```

Put the annotation on the outermost application service method. Re-entering a lock the thread already holds is fine, because that lock was taken outside the transaction. `ddk.concurrency.lock.inside-transaction=warn` logs instead of throwing, and `ignore` turns the check off.

For code that is not a Spring bean method, inject `AggregateLocks`:

```java
aggregateLocks.execute("order", orderId, () -> transaction.execute(status -> ...));
```

An operation that changes several aggregates of one type, such as reserving stock for every line of an order, takes all the locks at once:

```java
aggregateLocks.executeAll("sku", skuIds, () -> transaction.execute(status -> ...));
```

A consumer of at-least-once messages that also needs a lock puts the event starter's `IdempotentConsumer` inside it. `handle` opens the transaction when there is none, so the lock, the transaction and the inbox registration nest correctly without a `TransactionTemplate`:

```java
aggregateLocks.executeAll("sku", skuIds, () -> idempotentConsumer.handle("inventory.order-placed", eventId, () -> ...));
```

The locks are acquired in a fixed order (sorted by lock name), whatever order the IDs are passed in. Two operations that need the same aggregates therefore never hold one lock each while waiting for the other's. Nesting `execute` calls by hand does not give this guarantee. If any lock cannot be acquired in time, the ones already held are released and `AggregateBusyException` is thrown.

## Duplicate-submit protection

`@Idempotent` registers `<key-prefix>idempotent:<scope>:<key>` with `SET NX`, a random token as the value, and a TTL before the method runs.

- The key should come from the client and stay the same across retries, such as a request ID generated when the form is opened.
- A second call with the same key inside the TTL throws `DuplicateRequestException` (`DUPLICATE_REQUEST`, 409). The first result is not replayed.
- If the method throws, the registration is removed and the client can retry with the same key. Only the call's own registration is removed: a call that ran past the TTL, while another call registered the same key, leaves that other registration alone.
- If the method succeeds but Redis does not answer when the lock is released, the call still succeeds and the registration stays, so a retry is rejected. The failure is logged; the lock is no longer renewed and expires on its own, within 30 seconds with the default watchdog timeout.
- If removing the registration fails (Redis unreachable), the method's own exception still reaches the caller, with the Redis failure attached as suppressed; the registration then expires with its TTL.
- `scope` defaults to the declaring class's full name, the method name and the full names of its parameter types, for example `com.acme.OrderService#place(com.acme.PlaceOrderCommand)`. Classes with the same simple name in different packages, and overloads, do not share registrations, including overloads whose parameter types share a simple name (`java.util.Date` and `java.sql.Date`). A proxy does not change the scope.
- A duplicate is rejected before the lock is requested, so it does not spend the lock's wait time.

What it guarantees: within the TTL, at most one call with a given key is admitted at a time, and a call that failed can be retried. It does not make side effects exactly-once. A call that outlives the TTL can overlap with a retry, and a call that succeeded keeps its registration only until the TTL ends. Payments and other operations that must happen once need a business unique key, a database state check, or the external system's own idempotency key.

This protects against double clicks and client retries. For consumers of at-least-once messages, use `IdempotentConsumer` from the event starter, which registers the message in the same database transaction as the handler's writes.

## Rate limits

```java
@RateLimit(limit = 20, period = "1m", key = "#query.tenantId()")
public PageResponse<OrderResponse> search(OrderQuery query) { ... }
```

- Each key has its own budget of `limit` calls per `period`; a typed identifier contributes its raw value. Without `key`, the whole use case shares one budget.
- The count lives in Redis (Redisson's `RRateLimiter`), so all instances share it.
- Over the limit, `RateLimitedException` (`RATE_LIMITED`) is thrown and the web starter answers 429.
- It runs before `@Idempotent` and `@AggregateLock`: a limited call does not register its request key and does not wait for a lock.
- The limit and period are part of the Redis key, `<key-prefix>rate:<scope>:<limit>/<period>:<key>`. Changing them in code takes effect on deployment, and the old keys expire after two idle periods.

This is a business limit, such as exports per tenant or SMS codes per phone number. It runs inside the application after the request has been parsed, so it does not replace gateway rate limiting against traffic floods.

## Configuration

| Property | Default | Description |
|---|---|---|
| `ddk.concurrency.enabled` | `true` | Turn the annotations and the client off, for local troubleshooting only |
| `ddk.concurrency.key-prefix` | `ddk:` | Prefix of every Redis key; set it per application on a shared Redis |
| `ddk.concurrency.lock.wait-time` | `3s` | Default time to wait for a lock |
| `ddk.concurrency.lock.lease-time` | | Default time to hold a lock; unset means the watchdog renews it |
| `ddk.concurrency.lock.inside-transaction` | `fail` | What to do when a lock is acquired inside a transaction: `fail` throws, `warn` logs, `ignore` does not check |
| `ddk.concurrency.idempotent.ttl` | `10m` | Default lifetime of a request registration |
| `ddk.concurrency.tenant-scoped` | `false` | Put the tenant from `OperatorContext` into the keys of `@Idempotent` and `@RateLimit`, see [Tenants](#tenants) |

## Not covered yet

- The reference example does not use this starter yet, because it runs without Redis
- A lock is only as reliable as a single Redis: after a failover, a lock that was not yet replicated can be granted twice. Keep the version check on the aggregate

## Tenants

By default the keys of `@Idempotent`, `@RateLimit` and `@AggregateLock` are the prefix, the scope and the value of the key expression; they do not include the tenant. Two tenants whose business keys coincide, such as request ids or order numbers that each tenant counts from 1, share a registration or a quota: the second request is rejected as a duplicate, or both count against one limit. Nothing leaks, but requests fail.

With `ddk.concurrency.tenant-scoped=true`, `@Idempotent` and `@RateLimit` put the tenant from `OperatorContext` in front of the key:

| Annotation | Key |
|---|---|
| `@Idempotent` | `<key-prefix>idempotent:<scope>:@<tenant>:<key>` |
| `@RateLimit` | `<key-prefix>rate:<scope>:<limit>/<period>ms:@<tenant>:<key>`; without a `key`, each tenant gets its own quota for the use case |

- A call without a tenant uses `-:` in place of `@<tenant>:` and shares one registration space and one quota with every other call without a tenant. It does not fail: these annotations only reject calls and return no data, and endpoints without a signed-in user, such as a login, still need a rate limit.
- A tenant id with a colon or a control character fails, because `@a:b:c` could be tenant `a` or tenant `a:b`.
- `@AggregateLock` is not affected. An aggregate id identifies one aggregate, and two tenants that lock the same id only wait for each other. When ids are only unique within a tenant, put the tenant into `id`.
- Off by default, because key formats are part of the [compatibility contract](../../docs/COMPATIBILITY.md). During the rolling deployment that turns it on, old and new instances use different keys, so a request retried across them can run twice; turn it on when duplicate submits are rare, or drain the old instances first.

`ddk-example-inventory` runs with `--spring.profiles.active=tenant` to show this: sales channels are the tenants, request ids and availability quotas are per channel, and the stock is shared.

## Common errors

| Symptom | Cause | Fix |
|---|---|---|
| `@AggregateLock on X.y needs a RedissonClient: configure spring.data.redis.* or declare a RedissonClient bean` | No Redis connection and no `RedissonClient` bean; the call refuses to run without the lock | Configure `spring.data.redis.*` or declare a `RedissonClient` |
| Startup fails: `ddk-concurrency-starter creates a RedissonClient for standalone Redis only` | Spring Boot is configured for Sentinel or Cluster | Declare your own `RedissonClient` bean for that topology |
| `Lock [...] is being acquired inside a transaction and would be released before the commit` | The lock is taken inside a transaction that started earlier, so another caller could read data that is not committed yet | Take the lock first and start the transaction inside it; `ddk.concurrency.lock.inside-transaction=warn` only logs |
| A request is rejected as a duplicate although this tenant never sent it | Another tenant used the same business key; keys do not include the tenant | Set `ddk.concurrency.tenant-scoped=true`, see [Tenants](#tenants) |
| `Expression "..." on X.y evaluated to an empty key` | The SpEL key resolved to `null` or blank | Fix the expression, or validate the argument before the call |
| `CancellationException` while waiting for a lock | The thread was interrupted, for example during shutdown; this is not a busy lock | Do not retry it as if the lock were busy |
| A guarded call takes about 5 seconds and then fails with 500 while Redis is down | Redisson retries the connection before it gives up | See [When Redis is down](#when-redis-is-down) |
