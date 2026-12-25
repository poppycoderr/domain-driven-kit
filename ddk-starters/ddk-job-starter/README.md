# DDK Job Starter

Scheduled jobs that run on one instance at a time. It turns on Spring's `@Scheduled` and wires [ShedLock](https://github.com/lukas-krecan/ShedLock), with the lock kept in Redis.

```text
instance A  @Scheduled fires ──► lock ddk:job-lock:<app>:<job>  acquired  ──► run the job ──► release (not before at-least-for)
instance B  @Scheduled fires ──► lock ddk:job-lock:<app>:<job>  held by A ──► skip this round
```

## In 30 seconds

1. Add the dependency and point Spring Boot at Redis (or see [Without Redis](#without-redis)):

   ```xml
   <dependency>
       <groupId>com.domaindrivenkit</groupId>
       <artifactId>ddk-job-starter</artifactId>
   </dependency>
   ```

   ```yaml
   spring:
     data:
       redis:
         host: localhost
         port: 6379
   ```

2. Add `@Scheduled(cron = "...")` and `@SchedulerLock(name = "closeExpiredOrders", lockAtLeastFor = "5s")` to a method in `adapter.job`. No `@EnableScheduling` is needed.
3. Check it: start two instances. Each round runs on one of them, and `redis-cli --scan --pattern 'ddk:job-lock:*'` shows the lock while it is held.

## Usage

```xml
<dependency>
    <groupId>com.domaindrivenkit</groupId>
    <artifactId>ddk-job-starter</artifactId>
</dependency>
```

```java
package com.acme.order.adapter.job;

@Component
public class OrderJobs {

    private final OrderService orders;

    @Scheduled(cron = "0 */5 * * * *")
    @SchedulerLock(name = "closeExpiredOrders", lockAtLeastFor = "5s")
    public void closeExpiredOrders() {
        orders.closeExpired();
    }
}
```

- The job class lives in `adapter.job` and only calls an application service. `CommonArchRules.SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER` checks this in generated projects.
- `@SchedulerLock(name = ...)` is what makes the job exclusive. A `@Scheduled` method without it runs on every instance, which is right for per-instance work such as refreshing a local cache. To make forgetting it a build failure, add the optional rule `CommonArchRules.SCHEDULED_JOBS_MUST_BE_LOCKED` to your architecture test.
- The lock is stored through the application's Spring Data Redis connection (`spring.data.redis.*`). To keep it elsewhere, such as in the database, declare your own ShedLock `LockProvider` bean and it replaces the Redis one.
- No `@EnableScheduling` or `@EnableSchedulerLock` is needed.

## Tenants

A scheduled job starts with no operator in `OperatorContext`. With `ddk-mybatis-starter`'s multi-tenancy on, its first query fails, and it should: the job has to say which tenant it works for. Do that in the job, one tenant at a time, as a system operator:

```java
@Scheduled(cron = "0 */5 * * * *")
@SchedulerLock(name = "closeExpiredOrders")
public void closeExpiredOrders() {
    for (String tenant : tenants.activeTenantIds()) {          // your own source of tenants
        OperatorContext.runAs(new Operator("job:closeExpiredOrders", null, tenant), orders::closeExpired);
    }
}
```

- `runAs` restores the scheduler thread afterwards, so one tenant never leaks into the next round or the next job.
- Use an operator ID that names the job. It ends up in the audit fields of what the job writes.
- Catch failures per tenant if one tenant's failure should not stop the others.
- Do not turn off the tenant interceptor, or exempt the mapper, to make a job pass. That reads every tenant's data.

## How the lock behaves

| Setting | Meaning |
|---|---|
| `lockAtMostFor` | The lock expires after this time even if the instance died while holding it. Set it longer than the job normally takes; another instance can take over only after it expires |
| `lockAtLeastFor` | The lock is kept at least this long even if the job finishes sooner. Without it, a job that is done within milliseconds releases the lock before the timer of a second instance fires, and the same round runs twice. Set it to more than the clocks differ and less than the time between two rounds |

Both have defaults under `ddk.job.lock.*` and can be set per job on `@SchedulerLock`. The default of `at-least-for` is `0s`; startup lists the locked jobs that have no minimum of their own, unless the property is set explicitly. A job that outlives `lockAtMostFor` can overlap with the next run on another instance, so a job should still be safe to run twice.

## Without Redis

A local environment often has no Redis. With the default store and no Redis connection there is no `LockProvider`, and a job that carries `@SchedulerLock` fails when it fires. Choose the local store for that environment:

```yaml
ddk:
  job:
    lock:
      store: local
```

Locks then live in the memory of the current process. Jobs with the same name still do not overlap inside that process, and `lockAtMostFor` / `lockAtLeastFor` keep their meaning. Nothing is shared between instances, so this is for a single instance only; the starter logs a warning at startup. It has to be chosen explicitly: a missing Redis connection never switches to it silently.

## Configuration

| Property | Default | Description |
|---|---|---|
| `ddk.job.enabled` | `true` | Turn scheduling off, for example in a local environment that should only serve the API |
| `ddk.job.lock.store` | `redis` | Where locks are kept. `local` keeps them in the memory of the current process: no Redis needed, single instance only |
| `ddk.job.lock.at-most-for` | `10m` | Default `lockAtMostFor` |
| `ddk.job.lock.at-least-for` | `0s` | Default `lockAtLeastFor` |
| `ddk.job.lock.key-prefix` | `ddk:job-lock` | Prefix of the Redis key; the full key is `<prefix>:<spring.application.name>:<job name>` |

## Where it does not fit

- It is not a distributed scheduler: no sharding, no retries, no console, no manual trigger. For those, use a scheduling platform.
- XXL-Job has no DDK starter. XXL-Job is licensed under GPL-3.0 and DDK under Apache-2.0, so DDK does not link against it. Configure `XxlJobSpringExecutor` in your application as its documentation describes; `SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER` covers `@XxlJob` methods as well.

## Common errors

| Symptom | Cause | Fix |
|---|---|---|
| A job runs on every instance | The method has `@Scheduled` but no `@SchedulerLock` | Add `@SchedulerLock(name = ...)`; the optional rule `CommonArchRules.SCHEDULED_JOBS_MUST_BE_LOCKED` makes forgetting it a build failure |
| A locked job fails every time it fires in a local environment | No Redis connection, so there is no `LockProvider` | Set `ddk.job.lock.store=local` for that single-instance environment |
| The job's first query fails with `Multi-tenancy is enabled but OperatorContext has no tenant` | A job starts with no operator | Run it per tenant with `OperatorContext.runAs(...)`, see [Tenants](#tenants) |
| The same round runs twice on two instances | The job finished before the second instance's timer fired and has no `lockAtLeastFor`, or it took longer than `lockAtMostFor` | Set `lockAtLeastFor`, raise `lockAtMostFor`, and keep the job safe to run twice |
| `SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER` fails | The job class is outside `adapter.job` | Move it there and let it call an application service |
