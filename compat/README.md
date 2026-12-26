# Cross-version data fixtures

Data that DDK stores or sends outlives one deployment: during a rolling upgrade, old and new instances read each other's messages, tables and Redis entries. The Java API check (japicmp) does not see any of that, so these fixtures do.

`generator/` is a small application that depends on a **released** DDK version from Maven Central and writes data exactly as that version produces it. It is not part of the DDK build.

```bash
cd compat/generator
mvn -Dddk.version=0.10.0 compile exec:java    # writes target/compat/0.10.0/
```

| File | Produced by | Read by |
|---|---|---|
| `rocketmq-message.json` | the event starter's RocketMQ transport: topic, tag, keys, all message properties, body | `EventDataCompatibilityTest` |
| `outbox-publication.json` | Spring Modulith's `event_publication` row for an `@IntegrationEvent` | `EventDataCompatibilityTest` |
| `processed-message-table.json` | the processed message table: schema and the row of an idempotent consumer | `EventDataCompatibilityTest` |
| `projection-pending-table.sql` | the projection mark table: schema, due index and one mark with a tenant | `PendingTableCompatibilityTest` |
| `concurrency-keys.json` | the default scope of `@Idempotent` and `@RateLimit`, and the Redis keys they register | `ConcurrencyKeyCompatibilityTest` |
| `redis.json` | a value through the Redis starter's serializer, the cache invalidation messages, an aggregate lock key | `RedisValueCompatibilityTest`, `CacheMessageCompatibilityTest`, `LockKeyCompatibilityTest` (as `lock-key.txt`) |

The fixtures live in `shared/resources/compat/` and are on the test class path of every starter. `releases.txt` lists the releases that were checked, oldest first. Most releases write exactly what the one before them wrote, so a file is stored only under the release that changed it, and `Releases.read(version, file)` returns the nearest one at or before that version. Random IDs do not count as a change. Each test runs once for every listed release and checks both directions: the current code reads what that release wrote, and writes the same thing, so an old instance can read it too.

A change that has to break one of them is a deliberate break: it goes under **Breaking** in the changelog with a rolling-upgrade path, and the test records which releases differ and how, as `ConcurrencyKeyCompatibilityTest` does for the default scope of 0.10.0. Every other release must match the current code exactly.

## After a release

The fixtures of a release are generated once, from its artifacts on Maven Central, and never regenerated:

```bash
cd compat/generator
mvn -Dddk.version=X.Y.Z compile exec:java      # writes target/compat/X.Y.Z/
cd ../..
compat/install-fixtures.sh X.Y.Z                 # lists the release, and stores the files that differ from the release before it
```

The build passes the API baseline (`api.baseline.version` in the root pom) to the tests, and they fail when that release is not listed. Moving the baseline to a new release therefore needs this step in the same change.
