# DDK Event Starter

Publishes the domain events that aggregate roots collect, and hands the ones marked `@IntegrationEvent` to Spring Modulith for reliable delivery outside the process.

```text
aggregate.registerEvent(e) ──► repository save ──► DomainEventPublisher ──► Spring ApplicationEventPublisher
                                                                              │
             in-process   @TransactionalEventListener(AFTER_COMMIT) ◄──────────┤
             out-of-process (@IntegrationEvent + Spring Modulith)  ◄──────────┘
                            recorded in event_publication in the same transaction,
                            sent to Kafka / AMQP / JMS / Spring Messaging after commit
```

## In 30 seconds

1. Add the dependency:

   ```xml
   <dependency>
       <groupId>com.domaindrivenkit</groupId>
       <artifactId>ddk-event-starter</artifactId>
   </dependency>
   ```

2. In an aggregate, call `registerEvent(new OrderPlacedEvent(...))`; save it through a `GenericRepositoryImpl` repository inside a `@Transactional` service method.
3. Check it: a `@TransactionalEventListener(phase = AFTER_COMMIT)` method receives the event once the transaction commits, and not at all when it rolls back.

Integration events (`@IntegrationEvent`) also need Spring Modulith's `event_publication` table: let Modulith create it with `spring.modulith.events.jdbc.schema-initialization.enabled=true`, or create it in your migrations.

## Usage

```xml
<dependency>
    <groupId>com.domaindrivenkit</groupId>
    <artifactId>ddk-event-starter</artifactId>
</dependency>
```

`GenericRepositoryImpl` publishes an aggregate's events after a successful write, still inside the business transaction. A subscriber picks when it runs:

- **`@EventListener`** runs in the same transaction, for work that must commit or roll back with the business: translating to an integration event, which goes through the outbox and must be published inside the transaction, or marking a projection.
- **`@TransactionalEventListener(phase = AFTER_COMMIT)`** runs after the commit and not at all on a rollback, for side effects that may be lost but must never announce a change that did not happen, such as a notification.

## Integration events

Mark a domain event that other services need, and name its destination:

```java
@IntegrationEvent(value = "user-events", key = "userId", id = "eventId")
public record UserRegisteredEvent(UUID eventId, UserId userId, String username, Instant occurredOn) implements DomainEvent {
}
```

The annotation lives in `com.ddk.core.domain` and is plain JDK, so the domain layer still depends on no framework. To deliver the events, add Spring Modulith's JDBC registry and a broker module:

```xml
<dependency>
    <groupId>org.springframework.modulith</groupId>
    <artifactId>spring-modulith-starter-jdbc</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.modulith</groupId>
    <artifactId>spring-modulith-events-kafka</artifactId>   <!-- or -amqp, -jms, -messaging -->
</dependency>
```

The Modulith versions are managed by the DDK BOM.

| Step | Behavior |
|---|---|
| Publish | The event is written to `event_publication` in the business transaction. It shares the `DataSource` and transaction with MyBatis-Plus, so a rollback leaves no record |
| Deliver | After commit, Modulith sends the event to `value()`: a Kafka topic, an AMQP exchange, a JMS destination or a `MessageChannel` bean |
| Key | `key()` names a no-argument accessor; a typed identifier contributes its raw value. Messages with the same key go to the same partition; see [Ordering](#ordering) for what that does and does not guarantee |
| Event ID | `id()` names an accessor whose value goes into the `ddk-event-id` header. It must be part of the event, not generated at delivery time, so that a resubmitted event keeps the same ID |
| Failure | A failed delivery stays in `event_publication` and can be resubmitted through Modulith's `IncompleteEventPublications` / `FailedEventPublications` |
| Payload | Typed identifiers are written as raw JSON values, e.g. `"userId":42`, by the `IdentifierJacksonModule` this starter registers |

If the application declares its own `EventExternalizationConfiguration`, DDK's selection backs off.

### Publish inside a transaction

Integration events leave through the transaction: recorded when published, delivered after the commit. Published without a transaction, an event is never delivered, and Spring Modulith still writes a publication record that stays incomplete. DDK checks at the moment of publishing and, by default, throws:

```text
IllegalStateException: com.acme.order.OrderPaid was published outside a transaction and will not be delivered:
publish integration events inside the transaction that changes the data, for example from a @Transactional service method
```

The check runs before Modulith records the event, so a failed publication leaves nothing behind. `ddk.event.outside-transaction=warn` logs instead of throwing, and `ignore` restores the old silence; with either, the incomplete record is written as before.

### RocketMQ

Spring Modulith has no RocketMQ module, so this starter provides one. Add the client instead of a Modulith broker module, and point it at a NameServer:

```xml
<dependency>
    <groupId>org.apache.rocketmq</groupId>
    <artifactId>rocketmq-client</artifactId>   <!-- version managed by the DDK BOM -->
</dependency>
```

```yaml
ddk:
  event:
    rocketmq:
      name-server: localhost:9876
```

```mermaid
sequenceDiagram
    participant App as Application service
    participant DB as event_publication
    participant L as DDK RocketMQ listener
    participant MQ as RocketMQ
    App->>DB: record event (business transaction)
    Note over App,DB: commit
    DB-->>L: after commit
    L->>MQ: send to topic:tag, queue chosen by key hash
    MQ-->>L: SEND_OK
    L->>DB: mark publication completed
```

| Aspect | Behavior |
|---|---|
| Target | `value()` is `topic` or `topic:tag`, the same convention as rocketmq-spring |
| Key | Messages with a key go to a queue chosen by the key's hash, so one aggregate's events share a queue (see [Ordering](#ordering)); the key is also set as the message keys for lookup in the console |
| Headers | `ddk-event-type`, `ddk-event-version` and `ddk-event-id` become user properties; read them with `MessageExt.getUserProperty(...)` |
| Payload | JSON from the application's `JsonMapper`; `String` and `byte[]` payloads are sent as they are |
| Failure | Any status other than `SEND_OK` fails the delivery, so the publication stays incomplete and can be resubmitted |
| Producer | An application `DefaultMQProducer` bean, such as the one rocketmq-spring registers, wins; otherwise DDK creates one from `ddk.event.rocketmq.*` |

The listener runs in Modulith's default listener mode and backs off when `spring.modulith.events.externalization.enabled=false` or `mode=outbox`. A Testcontainers test runs it against a real broker.

### Ordering

A key puts one aggregate's events into the same partition or queue, and the broker keeps the order in which they arrive there. It does not make them arrive in the order they were committed.

Delivery runs after commit on Spring's task executor, which is a thread pool by default. Two events committed shortly after each other are sent by two threads, and the second can reach the broker first. A test in this module saw three events of one aggregate arrive in reverse order.

| If you need | Do |
|---|---|
| Events of one aggregate in commit order | Set `spring.task.execution.pool.core-size=1`, so deliveries leave one at a time in the order they were submitted. This limits delivery throughput, and it does not hold with virtual threads enabled, where each delivery gets its own thread |
| Throughput | Keep the pool, and make consumers independent of order: carry the aggregate version or enough state in the event, and ignore or compensate for events that arrive late |

Resubmitting failed publications changes the order as well, so a consumer that breaks on reordering is fragile either way. The `ddk-mall` example takes the second approach: when a reservation arrives for an order that is already cancelled, the order context publishes the cancellation again.

## Consuming events

Declare a consumer as a bean. DDK subscribes, decodes the payload, reads the contract headers and, on request, deduplicates.

```java
@Component
public class OrderPlacedConsumer implements IntegrationEventConsumer<OrderPlacedPayload> {

    @Override
    public String group() {
        return "inventory";
    }

    @Override
    public String source() {
        return "order-events:placed";   // same form as @IntegrationEvent(value): topic or topic:tag
    }

    @Override
    public Class<OrderPlacedPayload> payloadType() {
        return OrderPlacedPayload.class;
    }

    @Override
    public void handle(ReceivedEvent<OrderPlacedPayload> event) {
        inventoryService.reserve(event.eventId(), event.payload());
    }
}
```

- A consumer is an entry point like a controller: put it in the adapter layer and call an application service.
- The payload type belongs to the consumer. It is the consumer's own copy of the publisher's contract with only the fields it uses, so the consumer does not depend on the publisher's classes.
- `ReceivedEvent` carries `eventId`, `type` and `version` from the `ddk-event-*` headers. `contract()` declares which type and versions the consumer understands, see [Consumer contracts](#consumer-contracts).
- Delivery is at least once. When `handle` throws, the message is delivered again.
- `idempotent()` returning `true` wraps `handle` in `IdempotentConsumer`, keyed by the event ID. It needs `ddk.event.inbox.enabled=true` and an event ID declared by the publisher; otherwise startup or the first message fails with a message that says so.
- The inbox records an event as handled under `<group>:<consumerId()>`. `consumerId()` defaults to the simple name of the implementing class, taken from the user class rather than a Spring proxy. Two idempotent consumers of one group with the same identity would skip each other's events, so startup fails instead: two classes with the same simple name, two beans of one class, or an anonymous class need an explicit `consumerId()`. Renaming a class changes its default identity, and events it already handled would be handled again if redelivered; fix `consumerId()` to the old name before renaming.

Where the messages come from:

| Source | Enabled by | Behavior |
|---|---|---|
| RocketMQ | `rocketmq-client` on the classpath and `ddk.event.rocketmq.name-server` | One consumer per group, subscribed to the group's topics and tags. Orderly consumption by default: a failed message suspends its queue and is retried, and later messages do not overtake it |
| In-process | `ddk.event.local-delivery.enabled=true` | For local development and tests without a broker. After commit the event is serialized and handed to the consumers of the same application on a single thread, through the same decoding. Nothing is persisted and failures are only logged |
| Anything else | Your own listener | Call `IntegrationEventDispatcher.dispatch(group, topic, tag, headers, json)` from a Kafka, AMQP or JMS listener to reuse decoding, headers and deduplication |

Do not put `idempotent()` on a consumer whose work must take a lock before its transaction starts. The inbox opens the transaction before `handle` runs, which would put the lock inside it, and `ddk-concurrency-starter` refuses to take a lock there. Call `IdempotentConsumer` yourself, inside the lock. It opens the transaction when there is none, so the nesting comes out right in one statement:

```java
// lock → transaction → inbox registration → your code → commit → unlock
aggregateLocks.executeAll("sku", skuIds, () ->
        idempotentConsumer.handle("inventory.order-placed", event.eventId(), () -> reserve(command)));
```

### A message that always fails

With orderly consumption, the default, a failed message is retried on its queue before anything behind it, and the RocketMQ client sets no limit on these retries. A message that fails every time therefore holds up every event that hashes to its queue until someone handles it. That happens when:

- the body is not valid JSON, or does not match `payloadType()`;
- an idempotent consumer receives a message without `ddk-event-id`;
- a consumer that runs in the event's tenant receives a message without `ddk-event-tenant`;
- the contract is `rejectOtherVersions()` and the version is unknown;
- the handler has a bug that fails on this payload every time.

Every retry logs a warning; from the tenth failure in a row it logs an error instead. With Micrometer present, `ddk.event.consume.failures{group}` reports how many times the longest failing queue of the group has failed in a row, and drops to 0 once it moves on. A queue that has not failed on this instance for five minutes no longer counts, for example after a rebalance gives it to another instance, which then reports it. Alert when it keeps growing. To move on, fix the cause and redeploy, or give the message a way out:

```java
@Bean
UndeliverableEventHandler parkUndeliverable(JdbcClient jdbc) {
    return event -> jdbc.sql("INSERT INTO parked_event (consumer_group, topic, tag, message_id, body, attempts) VALUES (?, ?, ?, ?, ?, ?)")
            .params(event.group(), event.topic(), event.tag(), event.messageId(), event.body(), event.attempts())
            .update();
}
```

```yaml
ddk:
  event:
    rocketmq:
      consumer:
        max-attempts: 10
```

When a message fails for the `max-attempts`-th time in a group, DDK hands it to the `UndeliverableEventHandler` with its headers, its body as received and the last exception. If the handler returns, the message counts as consumed and the queue moves on; if it throws, the message fails as before and is offered again on its next failure. On that last delivery, every matching consumer of the group runs, even after one of them has failed; on earlier ones the first failure stops the message, and the consumers after it wait for the redelivery. So one broken consumer does not make the others miss the event, and a consumer that already handled it may run again, as with any redelivery. The log names each consumer that failed. When you send a parked message again, all consumers of the group receive it. Where the message goes is the application's choice: its own table, a log, a ticket. DDK never drops a message on its own, so setting `max-attempts` without a handler fails at startup. The default, 0, keeps today's behavior.

With concurrent consumption, RocketMQ's retry limit sends a message to the dead-letter queue after 16 retries. With `max-attempts` set, DDK raises that limit to `max-attempts`, so the handler sees the message first.

## Tracing and metrics

Publishing and consuming are Micrometer observations, so they work with whatever the application already has and do nothing when it has no `ObservationRegistry`.

| Observation | When | Tags |
|---|---|---|
| `ddk.event.publish` | An event is sent to RocketMQ, or handed to local delivery | `messaging.destination.name` |
| `ddk.event.consume` | A message is processed by the consumers of one group | `messaging.destination.name`, `messaging.consumer.group.name` |

With tracing on the classpath, the publishing side writes the trace context into the message headers and the consuming side continues from it. One request that travels through several services, or several contexts of one application, is a single trace.

Two things to know:

- Events are sent on the task executor after the commit. The trace only reaches that thread if the context is propagated to it. `ddk-tracer-starter` sets this up; without it, declare a `ContextPropagatingTaskDecorator` bean yourself.
- An event that is resubmitted later, after a failed delivery or a restart, starts a new trace. The original context is not stored with the publication record.

A listener for another broker gets the consuming side for free by calling `IntegrationEventDispatcher.dispatch` with the message headers.

## Event contracts

Every delivered integration event carries contract headers:

| Header | Source | Purpose |
|---|---|---|
| `ddk-event-type` | `type()`, defaults to the simple class name | Consumers dispatch on this stable name, not on the Java class, so moving or renaming the class does not break them. Put the old name in `type()` when renaming |
| `ddk-event-version` | `version()`, defaults to `1` | Which shape of the payload this is |
| `ddk-event-id` | `id()` accessor | Deduplication, see below |
| `ddk-event-tenant` | `tenant()` accessor, omitted when not declared or `null` | The tenant the event belongs to, see [Tenants](#tenants) |

Evolution rules:

```text
same version     add optional fields only; consumers must ignore fields they don't know
breaking change  remove / rename a field, change its meaning or type
                 → new event class with version = N + 1 and the same type()
                 → publish both versions until every consumer has moved;
                   consumers declare the versions they understand in contract()
                 → then remove the old one
```

### Consumer contracts

A consumer that leaves `contract()` at its default receives every message on its topic and tag, whatever the type and version. During a breaking change both versions are published to the same place, so a consumer that only knows version 1 would decode version 2 into its version-1 payload and quietly ignore what changed. Declaring a contract prevents that:

```java
@Override
public EventContract contract() {
    return EventContract.of("order.placed", 1);   // the type and the versions this consumer understands
}
```

| Message | No contract | `EventContract.of(type, versions...)` |
|---|---|---|
| Another type, or no type header | Handled | Not given to this consumer |
| The type, a listed version | Handled | Handled |
| The type, another version, no version header, or one that is not a number | Handled, `version` is 0 when missing or invalid | Skipped with a warning, without decoding the payload |

Skipping is the default because it is what parallel publishing needs: the old consumer keeps handling version 1 and ignores the version-2 copies. Add `.rejectOtherVersions()` when there is no parallel publishing and an unknown version should stop the consumer until it is upgraded. The message then fails and the broker redelivers it. With orderly consumption, the default, its queue waits; with concurrent consumption, RocketMQ's retry limit applies and the message then goes to the dead-letter queue.

A blank type, no versions, or a version below 1 fails at startup.

At startup the starter scans the application's packages for `@IntegrationEvent` classes and fails fast when a declaration is wrong:

- `key()`, `id()` or `tenant()` does not name a no-argument accessor
- `version()` is below 1 or the target is blank
- two classes declare the same type and version

Without this check a typo would surface only after commit, when delivery fails and the publication is left `FAILED`.

## Tenants

`OperatorContext` lives on a thread. Events are sent after the commit on another thread, and a failed one may be sent again after a restart, so the publisher's context cannot travel with them. The tenant has to be part of the event's own data, like its ID:

```java
@IntegrationEvent(value = "order-events:placed", id = "eventId", tenant = "tenantId")
public record OrderPlacedMessage(String eventId, Long tenantId, Long orderId) {
}
```

The value goes into the `ddk-event-tenant` header. On the consuming side, a consumer chooses to run in that tenant:

```java
@Override
public boolean runInEventTenant() {
    return true;
}
```

- `handle` and the inbox registration then run as the system operator `ddk-event` (`IntegrationEventDispatcher.OPERATOR_ID`) in the event's tenant, through `OperatorContext.runAs`. The listener thread's previous context is restored afterwards.
- A message without the header fails and is redelivered by the broker. It is never handled without a tenant.
- Consumers that do not opt in do not read the header and run without an operator, as before. A tenant in a message is the publisher's claim, so switching identity on it is a decision the consumer makes for a source it trusts.
- Event IDs should be unique across tenants, such as UUIDs. The inbox is keyed by consumer and event ID only.

## Idempotent consumers

Delivery is at least once, so a consumer can see the same message twice. `IdempotentConsumer` runs a handler only once per consumer and message ID.

> **It relies on two things, and skips messages silently when they do not hold.**
>
> - **Message IDs are unique across tenants.** The key is the consumer and the message ID, without the tenant. If two tenants publish events with the same ID, for example order numbers that each tenant counts from 1, the second one is taken for a duplicate and never handled. Use a globally unique value, such as a UUID, as the event's `id()`.
> - **Messages come from a source the consumer trusts.** The tenant header is not signed, so whoever can write to the topic can use any ID and any tenant.
>
> The once-only guarantee covers the handler's writes in the same database transaction, for as long as the record is kept. Side effects outside the database can happen twice.

```java
@KafkaListener(topics = "user-events")
void on(UserRegisteredEvent event, @Header("ddk-event-id") String eventId) {
    idempotentConsumer.handle("welcome-mail", eventId, () -> mailService.sendWelcome(event.userId()));
}
```

With RocketMQ, read the ID from the message's user properties: `message.getUserProperty("ddk-event-id")`.

```text
handle(consumer, messageId, handler)            joins the caller's transaction, or starts one
  savepoint: INSERT (consumer, message_id)       primary key conflict → roll back to savepoint, return false
  handler.run()                                  throws → the whole transaction, including the insert, rolls back
  return true
```

- The insert and the handler's own writes share one transaction. A failed handler leaves the message unprocessed, so a redelivery runs it again.
- The savepoint matters on PostgreSQL, which aborts the whole transaction after a failed statement. A duplicate rolls back only to the savepoint, and the caller's other writes still commit. A Testcontainers test verifies this.
- `purgeOlderThan(Duration)` removes old records in batches of 1,000, `purgeOlderThan(Duration, int)` with a batch size of your choice. Each batch looks up expired keys through the `processed_at` index and deletes them in one statement, so a large backlog never locks many rows at once. Keep records longer than the broker's longest redelivery window. [Maintenance](#operations) can do this on a schedule.

Enable it with `ddk.event.inbox.enabled=true`. It needs a `JdbcTemplate` and a transaction manager, and creates `ddk_processed_message` with `CREATE TABLE IF NOT EXISTS`, which works on MySQL, PostgreSQL and H2, plus an expiry index on `processed_at`. A table created by an earlier version gets the index on the next start. On other databases, or when a migration tool owns the schema, create both yourself and set `initialize-schema=false`; startup then logs a warning if the index is missing:

```sql
CREATE TABLE ddk_processed_message (
    consumer     VARCHAR(200) NOT NULL,
    message_id   VARCHAR(200) NOT NULL,
    processed_at TIMESTAMP    NOT NULL,
    PRIMARY KEY (consumer, message_id)
);
CREATE INDEX ddk_processed_message_expiry ON ddk_processed_message (processed_at);
```

## Operations

A failed delivery stays in Spring Modulith's `event_publication` table, and completed ones stay there too with the default completion mode. The inbox keeps every processed message. None of this cleans itself up. With `ddk.event.maintenance.enabled=true`, a background thread does it through Modulith's and the inbox's own APIs, never by editing tables:

```text
every ddk.event.maintenance.interval (1m)
  FailedEventPublications.resubmit(minAge = resubmit-min-age, batchSize = resubmit-batch-size,
                                   only publications with fewer than resubmit-max-attempts attempts)   0 = no limit
  CompletedEventPublications.deletePublicationsOlderThan(delete-completed-after)     0 keeps them
  IdempotentConsumer.purgeOlderThan(inbox-retention, inbox-purge-batch-size)       0 keeps them
```

- **Several instances.** With Modulith's default JDBC structure, resubmitting claims each publication with a conditional update to `RESUBMITTED`, and an instance that loses the claim skips it, so two instances do not resubmit the same failed publication. The legacy structure (`spring.modulith.events.jdbc.use-legacy-structure=true`) does not claim, and two instances can send it twice. When the application has a ShedLock `LockProvider`, a round runs under the lock `ddk-event-maintenance`, so one instance at a time maintains with either structure. `ddk-job-starter` provides one. Without a `LockProvider`, startup logs a warning. Delivery stays at least once in every case, so consumers that must not repeat work are idempotent.
- **Stuck publications.** Only publications that Modulith marks `FAILED` are resubmitted. A publication that was being delivered when the process was killed hangs in `PUBLISHED`, `PROCESSING` or `RESUBMITTED` and is never delivered, unless Modulith's staleness check marks it as failed. That check is off by default, and startup warns when maintenance is on without it. Turn it on for all three:

  ```yaml
  spring:
    modulith:
      events:
        staleness:
          published: 5m        # longer than a delivery takes, including the wait for a free thread
          processing: 5m
          resubmitted: 5m
  ```
- **Working off a backlog.** A round resubmits at most `resubmit-batch-size` publications, 100 per minute by default. After a broker outage that can take long: 1,000 failed publications need ten rounds. A round that fills its batch says so in the log. Raise `resubmit-batch-size`, for example to 2000: a round reads that many rows and hands them to the task executor, which still limits how many are sent at once.
- **Publications that never succeed.** By default a failed publication is resubmitted every round, forever. With `resubmit-max-attempts`, a publication that has been tried that many times, the first publication included, stays `FAILED` and is left for an operator; the `failed` count below shows it. Such publications do not take the place of others in a batch, but every round reads them again, so clean them up rather than letting them pile up. The count comes from Spring Modulith's `COMPLETION_ATTEMPTS` column, which the legacy structure does not record, so the limit has no effect there. Spring Modulith 2.2 has its own limit, `spring.modulith.events.resubmission.abandon-after-attempts`, which instead moves such a publication to `ABANDONED` on its last failure; use one of the two, not both. Abandoned publications are counted as `abandoned` below.
- **Replay window.** Resubmission and broker redelivery can bring a message back. `inbox-retention` must be longer than the longest time in which that can happen. Otherwise an idempotent consumer handles the message again after its record was purged. The default is 7 days.
- Each step fails on its own. A broken step is logged, and the others and the next round still run.

With Micrometer present, `ddk.event.publications{status}` reports how many publications are `published`, `processing`, `failed`, `resubmitted` or `abandoned`, and `ddk.event.publications.sample.age` how many seconds ago they were counted. Completed ones are not counted, but they are scanned: Spring Modulith's `event_publication` table has no index on `status`, so each `COUNT ... WHERE status = ?` reads the whole table. Measured with one million rows, each count took about 45 ms on PostgreSQL 17 and about 0.23 s on MySQL 8.4.

So the counts are not taken when the metrics are scraped. A background thread samples them every `ddk.event.metrics.publications.interval` (1 minute by default), five counts per sample, and the gauges report the last sample: the database load no longer grows with the scrape rate, and a value can be up to one interval old. When a sample fails, the gauges keep the previous one; after three failed samples in a row they report NaN until a sample succeeds, so watch `sample.age` as well. Every instance samples on its own, and all of them count the same shared table.

To make each count cheaper, keep completed publications short-lived with `ddk.event.maintenance` (`delete-completed-after`), or add an index on `status` to the table in your own migrations. Alert when `failed` stays above zero, or `published` keeps growing. A Grafana dashboard and alert rules for these metrics are in [`monitoring/`](../../monitoring).

## Configuration

| Property | Default | Description |
|---|---|---|
| `ddk.event.enabled` | `true` | Register the Spring-backed `DomainEventPublisher` |
| `ddk.event.inbox.enabled` | `false` | Register `IdempotentConsumer` |
| `ddk.event.inbox.table` | `ddk_processed_message` | Processed message table |
| `ddk.event.inbox.initialize-schema` | `true` | Create the table and its expiry index on startup |
| `ddk.event.rocketmq.name-server` | | NameServer addresses, separated by `;`. Setting it makes DDK create the producer |
| `ddk.event.rocketmq.producer-group` | `ddk-event-producer` | Producer group of that producer |
| `ddk.event.rocketmq.send-timeout` | `3s` | Timeout of one send |
| `ddk.event.rocketmq.consumer.enabled` | `true` | Consume from RocketMQ when the application declares consumers |
| `ddk.event.rocketmq.consumer.orderly` | `true` | Orderly consumption; `false` consumes concurrently and redelivers failed messages individually |
| `ddk.event.rocketmq.consumer.max-attempts` | `0` | Failures of a message in a group before it goes to the application's `UndeliverableEventHandler`; 0 means no limit |
| `ddk.event.outside-transaction` | `fail` | What to do when an integration event is published outside a transaction: `fail` throws where it is published, `warn` logs, `ignore` stays silent |
| `ddk.event.local-delivery.enabled` | `false` | Deliver integration events in-process to the consumers of the same application; development and tests only |
| `ddk.event.metrics.publications.enabled` | `true` | Register `ddk.event.publications` and sample the counts in the background |
| `ddk.event.metrics.publications.interval` | `1m` | Time between two samples, at least `1s`; the first sample is taken after this interval or 5 s, whichever is shorter |
| `ddk.event.maintenance.enabled` | `false` | Run the scheduled maintenance described in [Operations](#operations) |
| `ddk.event.maintenance.interval` | `1m` | Time between two rounds |
| `ddk.event.maintenance.resubmit-failed` | `true` | Resubmit failed publications |
| `ddk.event.maintenance.resubmit-min-age` | `1m` | Only resubmit publications that failed at least this long ago |
| `ddk.event.maintenance.resubmit-batch-size` | `100` | Publications resubmitted per round at most. Raise it to work off a backlog faster, see [Operations](#operations) |
| `ddk.event.maintenance.resubmit-max-attempts` | `0` | Attempts of a publication, the first one included, after which it is no longer resubmitted; 0 means no limit |
| `ddk.event.maintenance.delete-completed-after` | `7d` | Delete completed publications older than this; `0` keeps them |
| `ddk.event.maintenance.inbox-retention` | `7d` | Delete processed message records older than this; `0` keeps them. Longer than any redelivery or resubmission window |
| `ddk.event.maintenance.inbox-purge-batch-size` | `1000` | Processed message records deleted per statement; each batch commits on its own |
| `spring.modulith.events.*` | Spring Modulith | Registry schema, republishing on restart, completion mode, staleness |

## Common errors

| Symptom | Cause | Fix |
|---|---|---|
| `X was published outside a transaction and will not be delivered` | An integration event was published with no transaction, so Modulith cannot record it | Publish from the `@Transactional` method that changes the data; `ddk.event.outside-transaction=warn` only logs |
| SQL error that `event_publication` does not exist | Modulith's table was never created | Turn on `spring.modulith.events.jdbc.schema-initialization.enabled` or add the table to your migrations |
| `@IntegrationEvent on X has a blank target` or `must have version >= 1` | The annotation is incomplete | Give it a target and a version of 1 or more |
| `Integration event contract ... is declared by both A and B` | Two event classes claim the same contract | Give each its own contract name, or remove the duplicate |
| `X must declare a group and a source` | An `IntegrationEventConsumer` is missing its group or source | Implement both |
| `X is idempotent but the message has no ddk-event-id header` | The message was not produced by DDK, or a bridge dropped the header | Send through DDK, or keep the `ddk-event-id` header when forwarding |
| Startup fails: `ddk.event.rocketmq.name-server must not be empty` | The RocketMQ consumer is on without a name server | Set `ddk.event.rocketmq.name-server` |
| An idempotent consumer skips a message it never handled | Another message with the same ID was handled first, typically an event of another tenant whose ID is only unique per tenant | Use globally unique event IDs, such as UUIDs; see [Idempotent consumers](#idempotent-consumers) |
| `ddk.event.publications{status="published"}` stays above zero, and an event never arrives | The instance was killed while it delivered the event, and nothing looks for such publications | Turn on Modulith's staleness check next to `ddk.event.maintenance`, see [Operations](#operations) |
| A consumer receives nothing for its first 30 seconds; startup logged `Topic X was not found` | The topic did not exist when the consumer started, and the RocketMQ client looks again only every 30 seconds. The messages arrive after that | Create topics before starting their consumers |
| `ddk.event.publications{status="failed"}` stays above zero | Deliveries failed and were not resubmitted | See [Operations](#operations): turn on `ddk.event.maintenance` or resubmit through Modulith |
