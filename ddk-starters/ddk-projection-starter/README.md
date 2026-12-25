# DDK Projection Starter

Read models that follow the write model: a search index, a statistics table, a denormalized list view. A change is marked in the same transaction, the read model is refreshed after the commit, failures are retried, and the whole read model can be rebuilt.

```text
application service (one transaction)
  save the aggregate
  projections.markDirty("order-search", orderId)   -> a row in ddk_projection_pending
commit
  └─ background worker: OrderSearchProjection.refresh(orderId)
       load the order as it is now -> write it to the read model -> remove the row
```

## In 30 seconds

1. Add the dependency:

   ```xml
   <dependency>
       <groupId>com.domaindrivenkit</groupId>
       <artifactId>ddk-projection-starter</artifactId>
   </dependency>
   ```

2. Implement `Projection` as a bean (see [Refresh, not apply](#refresh-not-apply)), and call `projections.markDirty("order-search", orderId)` in the transaction that changes the aggregate.
3. Check it: after the commit the read model holds the new state, and the mark in `ddk_projection_pending` is gone. The table is created at startup unless `ddk.projection.initialize-schema=false`.

## Refresh, not apply

A projection does not apply each event's change to the read model. It regenerates one entry from the current state of the write model:

```java
@Component
@RequiredArgsConstructor
public class OrderSearchProjection implements Projection {

    private final OrderRepository orders;
    private final OrderSearchIndex index;      // your own port to the read store
    private final JdbcTemplate jdbc;

    @Override
    public String name() {
        return "order-search";
    }

    @Override
    public void refresh(String id) {
        orders.find(OrderId.of(Long.valueOf(id)))
                .ifPresentOrElse(order -> index.save(OrderDocument.from(order)), () -> index.delete(id));
    }

    @Override
    public void forEachId(Consumer<String> ids) {          // only needed for rebuilds
        jdbc.query("SELECT id FROM t_order", rs -> {
            ids.accept(rs.getString(1));
        });
    }
}
```

This shape was chosen because DDK aggregates are stored as state, not as an event log:

- **Repeating it is harmless.** `refresh` overwrites, so a retry changes nothing. Two refreshes of one entry that overlap are a different matter, see [Several instances](#several-instances).
- **Order does not matter.** Two events for one aggregate can arrive in any order; both lead to "load the current state".
- **A rebuild runs the same code.** There is no event history to replay, and none is needed.

Events only say which entry changed:

```java
@EventListener
public void on(OrderPaidEvent event) {
    projections.markDirty("order-search", event.orderId());
}
```

Use a plain `@EventListener` so the mark joins the transaction that raised the event.

## What the starter guarantees

| Situation | Behaviour |
|---|---|
| The transaction commits | The mark commits with it; the refresh starts right after |
| The transaction rolls back | No mark, no refresh |
| The process dies after the commit | The mark is still in the table; the next sweep picks it up |
| One entry is marked several times before it is refreshed | One refresh |
| The entry changes again while it is being refreshed | The mark survives that refresh and the entry is refreshed once more |
| `refresh` throws | Retried with a doubling delay, up to `max-retry-delay`; the error is kept in `last_error` |
| Several instances | An entry is claimed by one worker at a time; see below |
| The application shuts down | The worker finishes the entry it is refreshing, for up to 10 seconds, and claims no other; the rest is free for other instances at once |
| A worker pauses or dies mid-refresh | Its claim expires after `lease-time` and another worker takes over |

`markDirty` outside a transaction writes the mark at once and refreshes immediately.

## Several instances

All instances share the pending table. Each mark carries two identities:

| Column | Changes when | Answers |
|---|---|---|
| `generation` | the entry is marked again; a new random value, never reused | Has the entry changed since I started? |
| `claim_token`, `claimed_until` | a worker claims the mark, with a lease | Am I still the one handling it? |

```text
claim the mark (only if unclaimed, or the lease has expired)
refresh(id)                       read the source, write the read model
DELETE ... WHERE generation = the one I claimed AND claim_token = mine
  deleted      -> nothing changed since my claim; my write was the latest state
  not deleted  -> it changed, or my lease expired and someone took over:
                  my write may be stale, so mark the entry again
```

A worker that loses its lease during a long pause can still write an old snapshot when it wakes up. It cannot hide that: its acknowledgement misses and the entry is refreshed once more. The same holds when that refresh then fails, for example because an external write went through but its response was lost: a failure from a worker that no longer owns the mark also marks the entry again. When the entry still has a mark, only its generation changes, so the attempts and back-off of whoever holds it now are kept. **When no mark is left for an entry, the read model holds the state that was current at its last refresh.** The same holds for deletions: a stale write that brings a deleted entry back is followed by a refresh that removes it again.

The read model can show the stale snapshot for a moment, until that extra refresh runs. A read model that must never go back, even briefly, makes its writes conditional on the source version inside `refresh`: `WHERE source_version < ?` in SQL, `version_type=external_gte` in Elasticsearch. DDK aggregates carry that version (`AggregateRoot.version()`).

This relies on one thing from `refresh`: when it returns or throws, the writes it started are finished, written or failed. A write still in flight in the background could land after the extra refresh and is not corrected.

Choose `lease-time` longer than a normal refresh. Too short is not wrong, only wasteful: a slow refresh is taken over and the entry is refreshed twice.

## Tenants

With `ddk-mybatis-starter`'s multi-tenancy on, every statement needs a tenant from `OperatorContext`, and the background worker has none of its own. The pending table therefore stores the tenant with each mark:

- `markDirty` records the tenant of the current `OperatorContext`. The primary key is `(projection, tenant_id, entity_id)`, so an ID that is only unique within a tenant is two marks in two tenants.
- The worker refreshes a mark with a tenant as the system operator `ddk-projection` (`RefreshWorker.OPERATOR_ID`) in that tenant, through `OperatorContext.runAs`, and restores the thread afterwards. The tenant comes from the row, so a restart or another instance taking over refreshes in the same tenant.
- A mark without a tenant is refreshed without an operator, as before. In a multi-tenant application that means `refresh` fails at its first query and is retried with backoff, with the reason in `last_error`. The starter never guesses a tenant, and multi-tenancy is not relaxed to make a refresh pass.
- `rebuild` enumerates IDs in the caller's context, so it rebuilds the caller's tenant. Call it once per tenant inside `OperatorContext.runAs` to rebuild all of them. `pending` counts all tenants.

## Rebuilding

```java
long marked = projections.rebuild("order-search");   // marks every id, returns when the marks are written
long left = projections.pending("order-search");     // what is still waiting
```

A rebuild only marks; the worker does the refreshing. It survives a restart, because unprocessed marks stay in the table. It does not remove entries the write model no longer has: empty the read model first when that matters.

## Operations

A mark that keeps failing does not hold up the others. It is retried with a doubling delay, capped at `max-retry-delay`, and keeps its attempt count and last error in the table. A new mark for the entry makes it due at once but keeps both, so an entry that changes often and keeps failing still counts as failing until one refresh succeeds. To find and recover such marks, use `Projections`:

```java
List<FailedRefresh> failing = projections.failures("order-search", 20);   // tenant, id, attempts, last error, next attempt
int retried = projections.retryFailed("order-search");                    // after fixing the cause: retry now, not after the backoff
```

`retryFailed` keeps the attempt count, so a mark that fails again continues its backoff where it was. No manual table edits are needed.

With Micrometer on the classpath (for example through Spring Boot Actuator), the starter publishes:

| Meter | Type | Meaning |
|---|---|---|
| `ddk.projection.refresh{projection, outcome}` | Timer | Each refresh and its duration. `outcome` is `success`, `repeated` (the entry changed or was taken over meanwhile and is marked again) or `failed` |
| `ddk.projection.pending{projection}` | Gauge | Marks waiting, including retries |
| `ddk.projection.failing{projection}` | Gauge | Marks that failed at least once and wait for a retry |
| `ddk.projection.oldest.age{projection}` | Gauge, seconds | How long the oldest due mark has been waiting. A rising value means the worker is falling behind or stuck |

The three gauges of a projection share one scan of its marks, taken when they are scraped and reused for a second. The scan grows with the backlog: measured with one million marks for one projection, it took about 45 ms on PostgreSQL 17 and about 0.5 s on MySQL 8.4 (default buffer pool), against about 15 ms on both at 100,000. Scrape no more often than every 15–30 seconds if the backlog can grow that large. Useful alerts: `oldest.age` above a few sweep intervals, `failing` above zero for longer than `max-retry-delay`, and a rising `failed` rate. A Grafana dashboard and alert rules for these metrics are in [`monitoring/`](../../monitoring).

## Configuration

| Property | Default | Description |
|---|---|---|
| `ddk.projection.enabled` | `true` | Register `Projections` and process pending refreshes |
| `ddk.projection.table` | `ddk_projection_pending` | Name of the pending table |
| `ddk.projection.initialize-schema` | `true` | Create the table at startup; turn off when a migration tool owns the schema |
| `ddk.projection.sweep-interval` | `30s` | How often leftover marks are picked up: other instances', unfinished ones from before a restart, retries that are due |
| `ddk.projection.batch-size` | `100` | Marks read from the table at a time |
| `ddk.projection.retry-delay` | `5s` | Wait before the first retry; doubles with every failure |
| `ddk.projection.max-retry-delay` | `5m` | Upper bound of the retry wait |
| `ddk.projection.lease-time` | `2m` | How long a claimed mark belongs to one worker before another may take over |

Invalid values fail the application at startup: a batch size below 1, a duration that is zero or negative, or a `retry-delay` above `max-retry-delay`.

The starter is active when the application has at least one `Projection` bean, a `JdbcTemplate` and a transaction manager.

```sql
CREATE TABLE ddk_projection_pending (
    projection    VARCHAR(100) NOT NULL,
    tenant_id     VARCHAR(64)  DEFAULT '' NOT NULL,
    entity_id     VARCHAR(200) NOT NULL,
    version       BIGINT       NOT NULL,
    generation    VARCHAR(36),
    claim_token   VARCHAR(36),
    claimed_until TIMESTAMP,
    attempts      INT          NOT NULL,
    available_at  TIMESTAMP    NOT NULL,
    last_error    VARCHAR(500),
    PRIMARY KEY (projection, tenant_id, entity_id)
);
CREATE INDEX ddk_projection_pending_due ON ddk_projection_pending (available_at);
```

The index serves the sweep, which picks due marks by `available_at`. When an existing table lacks it, startup adds it with `initialize-schema=true` and only logs a warning with the statement otherwise: a missing index slows the sweep down but changes nothing else. Its effect has not been benchmarked.

### Upgrading from 0.8

0.8 created the table without `tenant_id`, `generation`, `claim_token` and `claimed_until`, and with a primary key that does not include the tenant. Changing a primary key is written differently in every database, so the starter copies the table instead, using statements that MySQL, PostgreSQL and H2 all accept:

```sql
CREATE TABLE ddk_projection_pending_upgrade AS SELECT * FROM ddk_projection_pending;
DROP TABLE ddk_projection_pending;
CREATE TABLE ddk_projection_pending (...);          -- the schema above
CREATE INDEX ddk_projection_pending_due ON ddk_projection_pending (available_at);
INSERT INTO ddk_projection_pending (projection, tenant_id, entity_id, version, generation, attempts, available_at, last_error)
    SELECT projection, '', entity_id, version, CONCAT('upgraded-', version), attempts, available_at, last_error
    FROM ddk_projection_pending_upgrade;
DROP TABLE ddk_projection_pending_upgrade;
```

- With `initialize-schema=true` (the default) startup runs these statements. Existing marks keep their state and count as having no tenant.
- With `initialize-schema=false` startup fails and prints the statements for your migration. It also fails when the table does not exist at all, instead of starting and failing on the first refresh.
- The copy is not atomic: MySQL commits each DDL statement on its own. If the upgrade stops halfway, `ddk_projection_pending_upgrade` is left behind, and the next start finishes the job instead of starting with an empty table. If the old table is still intact, it discards the copy and starts over. Otherwise it creates the new table and moves back the marks it does not have yet. With `initialize-schema=false` it fails and prints those statements instead.

Upgrade with the old instances stopped. Marks that 0.8 instances write while the table is being copied are lost, and 0.8 workers run the old protocol, which can leave a stale entry behind. If old instances did run during the upgrade, rebuild the projection afterwards. The `tenant_id` default keeps their inserts from failing in the meantime.

## Where it does not fit

- **Read models built from other services' events.** Those cannot be regenerated from a write model this application owns. Consume the events with `ddk-event-starter` and update the read model in the consumer.
- **High write rates.** One background thread per instance refreshes entries one at a time. There is no parallelism and no batching of writes to the read store.
- **The read store itself.** The starter does not talk to Elasticsearch or any other store; `refresh` does, with whatever client the application uses.
- **A mark that keeps failing is retried forever**, at most every `max-retry-delay`. There is no dead-letter state; find such marks with `Projections.failures` or the `ddk.projection.failing` gauge, see [Operations](#operations).

## Common errors

| Symptom | Cause | Fix |
|---|---|---|
| `Pending refresh table ... does not exist. Create it with: ...` | `initialize-schema` is off and the table is missing | Run the statements in the message, or add them to your migrations |
| `Pending refresh table ... has the structure of DDK 0.8 or an earlier 0.9 snapshot` | The table predates the current schema | Follow the upgrade steps in the message and in [Configuration](#configuration) |
| `No projection named X. Known projections: [...]` | `markDirty` or a rebuild used a name no bean returns from `name()` | Use one of the listed names |
| `Two projections are named X` | Two beans return the same `name()` | Give each projection its own name |
| `ddk.projection.retry-delay (...) must not exceed ddk.projection.max-retry-delay (...)` | The retry settings contradict each other | Raise `max-retry-delay` or lower `retry-delay` |
| Marks pile up and `attempts` keeps growing | `refresh` fails for those entries | Check the log and the failed refreshes, see [Operations](#operations) |
