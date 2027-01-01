# Changelog

All notable changes to Domain Driven Kit are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## Versioning

DDK follows [Semantic Versioning](https://semver.org/) with the usual 0.x caveat:

- **0.x**: a minor release (`0.1` → `0.2`) may contain breaking changes, and every one is listed under **Breaking** below. Patch releases (`0.1.0` → `0.1.1`) never break. The [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists what to do for each minor release, including schema migrations and behavior changes that are not API breaks.
- **1.0 onwards**: breaking changes only in major releases. The parts that [COMPATIBILITY.md](./docs/COMPATIBILITY.md#experimental-in-10) lists as experimental in 1.0, the previews among them, may change in a minor release; such a change is listed under **Changed** and marked as a preview change.
- Releases are tagged `vX.Y.Z` and published as [GitHub Releases](https://github.com/poppycoderr/domain-driven-kit/releases). From 0.10.0 on they are also on Maven Central under `com.domaindrivenkit`; earlier releases (groupId `com.ddk`) and snapshots are installed locally with [`scripts/ddk.sh`](./scripts/ddk.sh). [COMPATIBILITY.md](./docs/COMPATIBILITY.md) says what each kind of release may change.
- A release candidate, such as `1.0.0-RC1`, is tagged `vX.Y.Z-RCn` and published like a release, but as a GitHub pre-release. Maven orders it before the final version. It has a section of its own below, and the next candidate or the final release lists only what changed since

## [Unreleased]

### Breaking

- `ddk-mybatis` and `ddk-mybatis-starter` no longer bring in `cn.hutool:hutool-core`. DDK used it in ten places, and it added 1.5 MB to every application, three times the size of DDK's own jars together. To migrate: an application whose own code imports `cn.hutool` without declaring it no longer compiles; add `cn.hutool:hutool-core` with a version, 5.8.48 being the one DDK used. Nothing else changes for applications. This is an exception to the promise that 1.x upgrades need no code or build change beyond the version; [COMPATIBILITY.md](./docs/COMPATIBILITY.md#what-is-not-stable) now says what to expect of transitive libraries.

### Security

- springdoc 3.3.1: when the API documentation is requested concurrently, the server URL built from one request's `Host` header no longer appears in the document returned to another client. Affects DDK 1.3 and earlier, whose springdoc 3.2 line has no fix; an application can manage springdoc 3.3.1 itself.

### Changed

- The default snowflake IDs come from MyBatis-Plus's `Sequence` instead of Hutool. The layout and the epoch are the same, so new IDs sort after the existing ones and old and new instances can run together. As before, a clock that steps back by less than two seconds does not stop inserts. Without `ddk.mybatis.worker-id` and `ddk.mybatis.datacenter-id`, containers now derive one of up to 1024 identities instead of 32; two instances can still get the same one, and the startup warning stays.
- For a `@Query` field without a column name, and a sort field that cannot be looked up in the table, a name such as `userID` becomes the column `user_id`. It was `user_ID`, which only a database with case-sensitive column names tells apart.
- The compatibility, support, releasing and roadmap documents moved from the root of the repository to `docs/`.
- ArchGuard's hint for the layering rules fits the class it is given for. A class outside every layer that uses a type from one, typically a shared package that hands one context's repository to another, was told to move repository calls out of controllers. It is now told to move into its context's layer, or to use the other context's integration events or an exposed query.
- With multi-tenancy on, startup warns until `ddk.cache.tenant-scoped` and `ddk.concurrency.tenant-scoped` are set to a value. By default a cached result of one tenant is returned to the others, and two tenants cannot use the same idempotency key. With the data scope on, startup says that cached results are not narrowed to the caller's rows.
- The MCP starter's README and the examples take IDs as strings. MCP clients written in JavaScript round snowflake IDs passed as numbers, and the tool then finds nothing.
- Generated projects say where integration messages and their consumers go: `application.integration` (`business.integration` with three layers) and `adapter.messaging`.
- With the cache starter, startup warns when `spring.data.redis.timeout` is not set. Lettuce then waits 60 seconds for each command, so while Redis is down every cached call hangs that long before it falls back to the method.
- Startup warns about three settings that go wrong without a trace: `ddk.event.maintenance` without Spring Modulith's staleness check, which leaves the events of a killed instance undelivered; `@SchedulerLock` jobs without a minimum lock time, which can run the same round on two instances; and a RocketMQ topic that does not exist when its consumer starts, which delays the first messages by 30 seconds. Each warning names the setting to change. No default changes.
- A round of event maintenance that fills its batch says so and names `resubmit-batch-size`, which limits how fast a backlog is worked off.
- springdoc 3.3.1 (from 3.2.1). In Kotlin applications, a property with a default value is now optional in request schemas, and a schema used for both requests and responses gets a copy with the `Request` suffix; `springdoc.model-converters.kotlin-request-schema-customizer.enabled=false` keeps the old documents. Java applications see only fixes.
- MapStruct 1.7.0 (from 1.6.3) and Okio 3.19.0 (from 3.18.2). DDK brings the MapStruct annotations only; an application that also moves its `mapstruct-processor` to 1.7.0 should read the behavior changes in MapStruct's release notes, such as how update methods treat a `null` collection.
- Redisson stays on 4.8 in 1.x, because 4.9 moved a public type to another package. The concurrency starter's README describes a watchdog defect that 4.9 fixes, how a lease time avoids it, and how an application can use 4.9.

### Fixed

- A sort order sent in a request body as lowercase `asc`, or left out, sorts ascending. It sorted descending, because the order was only normalized when it was set in Java. A value other than `ASC` and `DESC` is now rejected with `VALIDATION_ERROR` instead of being taken for `DESC`. Affected: `PageQuery.sorts` read from JSON in every release up to 1.3.x.
- An MCP tool error contains its message once. Spring AI added the same text a second time.
- A shutdown waits up to 10 seconds for the projection refresh in progress and starts no other. The read model used to stay outdated until the lease of the interrupted refresh ran out, two minutes by default.
- When an event cannot be sent to RocketMQ, the exception says which one: contract, event ID and topic. Spring and Spring Modulith logged only the broker's message, once per event. The original exception is the cause.
- A cache eviction that cannot reach Redis is made up for. The old value used to stay in Redis after the outage and be served by every instance until its TTL, 30 minutes by default. The instance now stops reading that key from Redis and repeats the eviction until it succeeds.
- `scripts/ddk.sh` no longer fails while the newest release is tagged but not yet on Maven Central; it installs the release before it and says so.
- With `ddk.event.rocketmq.consumer.max-attempts`, one failing consumer no longer makes the consumers after it in the same group miss the event. On the last delivery before the message goes to the `UndeliverableEventHandler`, every matching consumer runs, and the log names those that failed. `IntegrationEventDispatcher.dispatchToEach` is the new method behind it.
- On PostgreSQL with several schemas in the `search_path`, `ddk.event.inbox` no longer creates a second processed message table when one already exists in a schema further down the path. The new, empty table hid the existing one, so messages that had been handled were handled again.

## [1.3.2] - 2027-01-01

A bug fix release for the event, projection, concurrency and job starters. **Applications that put method arguments into the name of `@SchedulerLock` should upgrade at once**, see Security. **Applications that use the projection starter on MySQL should upgrade first:** when several requests create data at the same time, `markDirty` deadlocks and rolls back business transactions. The other defects show up when several services share a database account, when Redis does not answer while a lock is released, when `resubmit-max-attempts` is set, and when an `Error` stops a background schedule. With a shared account, a missing pending table rolls back the business transaction as well. 1.3.1 is on GitHub only and was never published to Maven Central, so 1.3.2 is the first release there with the fixes of 1.3.1 below; upgrade from 1.3.0 directly. Nothing needs to change in the application. The public API, table schemas, message formats and Redis data are the same, so 1.3.0, 1.3.1 and 1.3.2 instances can run side by side.

### Security

- ShedLock 7.13.0 (was 7.12.0) fixes [GHSA-6wv2-wmv6-7pqg](https://github.com/lukas-krecan/ShedLock/security/advisories/GHSA-6wv2-wmv6-7pqg), rated critical: when the name of `@SchedulerLock` contains a method argument, such as `name = "rebuild-#{#tenant}"`, a Spring expression inside the argument was evaluated, so a caller who controls it could run code in the application. Fixed names, which the documentation, the examples and the generated projects use, and names from configuration are not affected. Affects every DDK release with `ddk-job-starter`; an application that cannot upgrade can manage ShedLock 7.13.0 itself.

### Fixed

- On MySQL, transactions that mark different new entries for a projection at the same time no longer deadlock. `Projections.markDirty` updated first and inserted when there was nothing to update; at the default isolation level, such an update locks the gap, so each transaction waited for the other's insert and one of them was rolled back, together with the business change. The more writes ran at once, the more failed: about a third to a half of the requests with ten clients creating entries. Affected: every release with the projection starter up to 1.3.1, on MySQL at `REPEATABLE READ`; `READ COMMITTED` avoids it there.
- A mark is no longer lost when the worker finishes and deletes an existing mark of the same entry just as a second transaction marks it again. The read model could keep an old state until the next change.
- The projection starter creates its pending table when another database or schema on the same server, visible to the same account, already has a table of that name. Startup used to take the other application's table for its own and create nothing, and the first `markDirty` then failed and rolled back the business transaction. This happened when several services share a MySQL or PostgreSQL account. The expiry index of the processed message table was skipped in the same way. Affected: 0.9.0 to 1.3.1 for the table, 1.1.0 to 1.3.1 for the index; an account that sees only its own database avoids both. A table name with a prefix, such as `ops.ddk_projection_pending`, now names the database on MySQL.
- A lock that cannot be released, for example because Redis times out, no longer turns a finished operation into a failure. The caller got the Redis exception instead of the result, and `@Idempotent` removed the registration, so a retry ran the same request a second time. The result, or the operation's own exception, now reaches the caller, and the release failure is logged.
- Publications that reached `ddk.event.maintenance.resubmit-max-attempts` no longer keep others from being resubmitted. They stay `FAILED` and are the oldest, so once there were `resubmit-batch-size` of them (100 by default) they filled every batch, and no other failed publication was resubmitted. Applications that do not set the limit were not affected.
- An `Error` such as `NoClassDefFoundError` during a projection refresh, a round of event maintenance or a sample of the publication counts no longer stops the schedule until the application restarts. It is logged, and the next round runs.
- `IdempotentConsumer.purgeOlderThan` ends when it is called inside a repeatable-read transaction and another instance has already deleted the records. It used to loop without end; scheduled maintenance runs outside a transaction and was not affected.

## [1.3.1] - 2026-12-22

A bug fix release for `ddk-concurrency-starter`. When a thread was interrupted, for example because its request was cancelled or the application was shutting down, an aggregate lock could stay in Redis until the application stopped, and a failed `@Idempotent` request could keep its registration. Applications that use `@AggregateLock` or `AggregateLocks` without a lease time, or `@Idempotent`, should upgrade. Nothing needs to change in the application, and 1.3.0 and 1.3.1 instances can run side by side: lock names, Redis data and the public API are the same.

### Fixed

- `@AggregateLock` and `AggregateLocks` no longer leave a lock in Redis when the thread is interrupted, for example because its request was cancelled. An interrupt while the lock was being acquired, or an interrupt flag still set when the operation ended, left the lock held without a lease time until the application stopped, and other operations on that aggregate failed with `AGGREGATE_BUSY`. Affected: every release up to 1.3.0; a lease time avoids it there. An interrupt while acquiring now always throws `CancellationException`, as documented; it could be a `RedisException`.
- `@Idempotent` removes the registration of a failed request when its thread was interrupted. The client's retry was rejected as a duplicate until the TTL.

## [1.3.0] - 2026-12-20

Spring Boot 4.2. DDK is built on Spring Boot 4.2.1, Spring AI 2.1.1 and Spring Modulith 2.2.0, seven months before open-source support for Boot 4.1 ends on 2027-07-31. An application moves its Spring Boot parent to 4.2 together with DDK 1.3; nothing else needs to change. Spring Modulith's JDBC schema is the same, so no migration is needed, and the data that 1.2.0 wrote reads back unchanged. DDK keeps its own retry limit for event publications rather than switching to Spring Modulith 2.2's new abandon policy, so failed publications stay `FAILED` and existing alerts keep working; a new `abandoned` count covers applications that choose Modulith's setting. Projects generated from the 1.2.0 archetypes pass their tests after the upgrade.

### Changed

- DDK is built on Spring Boot 4.2.1, Spring AI 2.1.1 and Spring Modulith 2.2.0 (from 4.1.3, 2.0.3 and 2.1.3); open-source support for Boot 4.1 ends on 2027-07-31. Projects generated from the archetypes get Boot 4.2.1. An application moves its Spring Boot parent to 4.2 together with DDK 1.3. Spring Modulith's JDBC schema is the same in 2.2, so the `event_publication` table needs no migration.
- `ddk.event.maintenance.resubmit-max-attempts` keeps its behavior: a publication tried that many times stays `FAILED` and is no longer resubmitted. Spring Modulith 2.2's own limit, `spring.modulith.events.resubmission.abandon-after-attempts`, moves such a publication to `ABANDONED` instead; the README says to use one of the two.
- The MCP starter (preview) still speaks MCP 2025-11-25: Spring AI 2.1.1 brings MCP Java SDK 2.2.1, which has the 2026-07-28 revision as a separate API that Spring AI's MCP server does not use yet.

### Added

- `ddk.event.publications{status="abandoned"}` counts publications that Spring Modulith 2.2 abandoned. A sample now takes five counts instead of four.

## [1.2.0] - 2026-12-09

A guardrail between bounded contexts. `ContextRules.tablesOwnedByOneContext` is an optional ArchGuard rule for modular monoliths that fails when two contexts map the same table, the coupling that dependency checks and Spring Modulith cannot see; `ddk-mall` runs it. Projects generated from the archetypes have one context, so nothing changes for them, and upgrading from 1.1.x only changes the version. A new evaluation task, where an order spends and refunds member points, gave the evidence for leaving out a rule of one aggregate per transaction; the domain catalog moved to the candidate pool, as the roadmap records.

### Added

- `ContextRules.tablesOwnedByOneContext(pattern)` in the ArchGuard starter, an optional rule for modular monoliths: a table mapped with MyBatis-Plus `@TableName` belongs to one context, matched by ArchUnit's slice notation such as `com.example.mall.(*)..`. When two contexts map the same table, ignoring case, quotes and schema, both mapping classes are reported as `TABLES_OWNED_BY_ONE_CONTEXT` with a hint to keep the mapping in the owning context. Spring Modulith and the slice rules check only code dependencies and miss a context that reads another one's table. `ddk-mall` runs the rule.
- `evals/` task `layer4-order-points`: member points spent when an order is placed and refunded when it is cancelled, so that two aggregates change together. The grader checks the HTTP contract and passes any design that keeps it; the README says what to note from each run's diff, as evidence for a possible rule about changing two aggregates in one transaction.

## [1.1.0] - 2026-12-04

What happens after a failure, and tenants carried all the way through. Everything is an addition and off by default where it changes behavior: a way out for messages and publications that keep failing, tenant-scoped cache, idempotency and rate-limit keys, an expiry index and batched cleanup for the processed message table, a Grafana dashboard and alert rules, `ddk.web.not-found-as-404`, and reproducible builds, so the files on Maven Central match the GitHub Release byte for byte. The tracer starter leaves preview; the MCP starter stays one. Two fixes change a response: a constraint on a controller parameter now gives `VALIDATION_ERROR`, and a page sorted by a field that is no column of the PO gives 400 `VALIDATION_ERROR` instead of 500. The [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists both and how to roll back; 1.0.x and 1.1 can run side by side on the same database. The outside trial the roadmap asked for before 1.1 was waived by the maintainer, as recorded in the roadmap.

### Added

- A way out for a RocketMQ message that always fails. With `ddk.event.rocketmq.consumer.max-attempts`, a message that fails that many times in a consumer group goes to the application's `UndeliverableEventHandler`, with its headers, its body as received and the last exception. If the handler returns, the message counts as consumed and an orderly queue moves on; if it throws, the message is retried as before. Setting a limit without a handler fails at startup, because DDK never drops a message on its own. The default, 0, keeps the old behavior: an orderly queue waits until the message succeeds
- `ddk.event.maintenance.resubmit-max-attempts`: a failed publication that has been tried that many times, the first publication included, is no longer resubmitted and stays `FAILED`. The default, 0, resubmits without limit as before
- Keys that carry the tenant, off by default. With `ddk.cache.tenant-scoped`, a cache keeps one entry per tenant from `OperatorContext` (`<prefix><cache>::@<tenant>:<key>`) and a call without a tenant fails; `ddk.cache.caches.<name>.tenant-scoped` turns it off for data that all tenants share. With `ddk.concurrency.tenant-scoped`, the keys of `@Idempotent` and `@RateLimit` carry the tenant, so each tenant has its own request ids and its own quota; calls without a tenant share one. `@AggregateLock` is unchanged. `ddk-example-inventory` has a `tenant` profile with sales channels as tenants, checked on the JVM and in the native image smoke test
- An expiry index on `processed_at` for the processed message table, created on startup, also for a table an earlier version created. `ddk.event.maintenance` purges the table in batches of `ddk.event.maintenance.inbox-purge-batch-size` (1,000) that commit one by one, so a large backlog no longer turns into one long `DELETE`. `IdempotentConsumer.purgeOlderThan(Duration, int)` and `prepare(boolean)` are new; with `ddk.event.inbox.initialize-schema=false` a missing index is logged with the statement that adds it
- `monitoring/`: a Grafana dashboard for projections, integration events and the two-level cache, and Prometheus alert rules for failing and lagging projections, failed publications, stuck consumer groups, send errors and Redis errors, with promtool unit tests that CI runs. `ddk-example-inventory` exposes `/actuator/prometheus`, and a test checks that the metrics the dashboard and the rules use appear there
- `evals/`: an evaluation set for coding agents. Four tasks on projects generated from the archetypes: a new aggregate on four and on three layers, a change to an existing table, and a prompt that suggests breaking a layering rule. Hidden tests grade the result; the architecture test and existing migrations must stay unchanged. `scripts/run-agent-eval.py --agent CMD` runs an agent; CI checks that every grader fails on the bare project and passes with the task's reference solution
- `ddk.web.not-found-as-404`, off by default: a `BusinessException` whose code is `NOT_FOUND` or ends in `_NOT_FOUND`, such as `ORDER_NOT_FOUND`, gets 404 instead of 400, with the same body and code, and the API docs list a 404 response. `BaseExceptionHandler(boolean)` is the new constructor behind it; the no-argument constructor keeps 400 for every business error
- Reproducible builds. `project.build.outputTimestamp` is set, and `scripts/set-release-version.sh` sets it to the commit time of the release tag, in the release workflow and in the maintainer's build for Maven Central alike, so both produce the same files byte for byte. CI rebuilds every change and compares the files with `maven-artifact-plugin`. After a release, `scripts/check-release-checksums.py X.Y.Z` compares the SHA-256 of every file of the GitHub Release with the file on Maven Central

### Fixed

- Projects generated from the archetypes had no `.gitignore`, so `git add -A` committed `target/`. They now ignore build output, IDE files and `.claude/settings.local.json`; the skills under `.claude/skills/` stay tracked. Both Maven's resources plugin and the archetype plugin drop `.gitignore` by default, so the archetype build turns that off, and the archetype integration tests check that the file is generated
- A constraint on a controller parameter, such as `@RequestParam("q") @Size(max = 5)` or `@PathVariable("id") @Positive`, failed with `400 BAD_REQUEST` and the generic message `Bad Request`, because Spring MVC reports it as `HandlerMethodValidationException` and the fallback handler answered it like any other MVC error. It is now `400 VALIDATION_ERROR` with each parameter under the name used in the request, as for `@Valid` request bodies. The HTTP status is unchanged; a client that matched `BAD_REQUEST` for these requests sees the documented `CommonError` code instead
- The ID generators in `ddk-example-user` and `ddk-mall` called Hutool's `IdUtil.getSnowflakeNextId()`, which ignores `ddk.mybatis.worker-id` and `datacenter-id`, although their comments said to set them for several instances. They now use the `IdentifierGenerator` that the MyBatis starter registers, the one behind `IdType.ASSIGN_ID`, and a test checks that the configured worker and data center end up in the IDs
- The native image of `ddk-example-inventory` never exited after SIGTERM: on JDK 25, Netty frees direct buffers through `Arena.ofShared`, which a native image supports only with `-H:+SharedArenaSupport`, so Lettuce's event loop threads failed during shutdown. The example now sets the build argument, SUPPORT.md says when an application needs it, and the native smoke test fails when the application does not stop within 30 seconds
- A projection mark that keeps failing no longer drops out of `ddk.projection.failing` and `Projections.failures` when its entry changes again. A new mark reset the attempt count and the last error, so an entry that changed often and never refreshed looked healthy. A new mark now makes the entry due at once and keeps both, until a refresh succeeds
- `scripts/ddk.sh` failed on JDK 21 updates before 21.0.8, deep in the Error Prone compiler, because it built every version from source. It now downloads a release from 0.10.0 on from Maven Central, which needs only Java 21, and checks for JDK 21.0.8 before it builds a snapshot from source. Releases before 0.10.0 still build on any JDK 21
- `GenericRepository.page` only sorts by a column of the repository's PO. A sort field may be the property name or the column name, and a column renamed with `@TableField` now sorts correctly. A field that is not a column, or a column marked `@TableField(select = false)`, fails with `VALIDATION_ERROR`, which the web starter answers with 400. Before, an unknown field reached the database and came back as 500 `SYSTEM_ERROR`. A column that is never selected, such as a password hash, could also be used to sort, and the order of the results gave away its relative values. `QueryParser.parse(query, entityClass)` is the new overload behind this; `parse(query)` keeps the identifier check only
- `ddk.event.consume.failures{group}` no longer stays at its last value when a rebalance moves a failing queue to another instance. The failures were cleared only by a success on the same instance, so the gauge kept reporting a queue this instance no longer consumed until it restarted, an alert that could not be cleared. A queue that has not failed on this instance for five minutes no longer counts; orderly consumption retries every second, so a queue that is still stuck here keeps counting

### Changed

- Generated projects, after a trial run of the 1.0.1 archetype: the skills for a new aggregate or feature have the application pre-generate IDs through an `*IdGenerator` port backed by the MyBatis starter's `IdentifierGenerator`, so events raised on creation carry the ID; they used to suggest `IdType.ASSIGN_ID`, which leaves the new aggregate without an ID until it is inserted. `AGENTS.md` and the skills say that a domain event needs `Instant occurredOn`, and the README explains the three warnings a new project logs at startup, that `Long` fields are JSON strings, and how to add API docs
- The tracer starter is no longer a preview, as COMPATIBILITY.md set out: export is tested in CI against an OpenTelemetry Collector container, which receives a request and its `@Async` work as one trace. Its properties and behavior now follow the same compatibility rules as the other starters
- Preview change, MCP starter: the audit log names the operator and tenant of each tool call, `MCP tool [cancel_order] by [support] in tenant [-] -> SUCCESS in 12 ms`, with `-` when there is none. The tool interception now wraps `@Idempotent`, `@AggregateLock` and `@RateLimit` on the same method, so arguments are checked first and a repeated request, a busy aggregate or a rate limit comes back to the agent with its error code and is audited. `ddk-mall`'s `cancel_order` takes a `requestId` and is `@Idempotent`, so an agent that retries after a timeout does not cancel twice
- Redisson 4.8.0 (was 4.7.0) and ShedLock 7.12.0 (was 7.10.1). Both are minor updates with no change to the API that DDK or applications use; ShedLock retries extending a kept-alive lock after a transient failure.
- Patch updates on the same lines: Spring Boot 4.1.3 (was 4.1.2), Spring AI 2.0.3 (was 2.0.2), Spring Modulith 2.1.3 (was 2.1.2), MyBatis-Plus 3.5.19 (was 3.5.18.1) and springdoc 3.2.1 (was 3.2.0). Projects generated from the archetypes use Spring Boot 4.1.3. DDK stays on Spring Boot 4.1 in 1.1; the MCP protocol is still 2025-11-25.

## [1.0.1] - 2026-11-13

A security release. It fixes a way to inject SQL through the row-level data scope of `ddk-mybatis-starter` when group or owner ids are strings. Applications that set `ddk.mybatis.data-scope.numeric-group-id` or `numeric-owner-id` to `false` should upgrade. Nothing else changes, and nothing needs to change in the application. The advisory is [GHSA-9cw9-2935-ch77](https://github.com/poppycoderr/domain-driven-kit/security/advisories/GHSA-9cw9-2935-ch77); 0.12.2 carries the same fix.

### Security

- A string data scope id can no longer inject SQL. With string group or owner ids, the data scope condition doubled single quotes but kept backslashes, which MySQL treats as escapes by default: a group id ending in a backslash made the next group id SQL, and read the rows of every tenant. A string data scope id that contains a backslash or a control character is now rejected before any SQL runs; ids with single quotes still work. Numeric ids, the default, were not affected. Affects every release since 0.8.0

## [1.0.0] - 2026-11-13

DDK 1.0. The contract in [COMPATIBILITY.md](./docs/COMPATIBILITY.md) now holds: breaking changes only in a major release, checked by the API check against the last release and by the compatibility fixtures of every release since 0.10.0. The MCP and tracer starters and the projection SPI stay previews and may change in a 1.x minor release. The published code is the same as [1.0.0-RC1](#100-rc1---2026-11-11), whose section below lists the four breaking changes from 0.12 and the [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) the steps; from 1.0.0-RC1 only the version changes. The candidate period was ended early without an outside trial, as recorded in COMPATIBILITY.md.

### Changed

- Built with Error Prone 2.52.0 and maven-compiler-plugin 3.16.0. Building DDK from source needs JDK 21.0.8 or later, as before.

## [1.0.0-RC1] - 2026-11-11

The first release candidate of 1.0. From 1.0 on, the contract in [COMPATIBILITY.md](./docs/COMPATIBILITY.md) holds: breaking changes only in a major release, checked by the API check against the last release and by the compatibility fixtures of every release since 0.10.0. Before the freeze, four things change that could not change afterwards: `ddk-seata-starter` is removed, `ObjectMapper` is renamed to `BeanMapper`, `EnumMapper` rejects an unknown value instead of returning `null`, and `Operator` becomes a final class with the same API. The MCP and tracer starters and the projection SPI are previews in 1.0 and may still change in a 1.x minor release. This candidate includes the security fixes of 0.12.1. It stays a candidate for at least two weeks, until it has been tried in a project outside this repository; the [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists the steps from 0.12, and reports go to the [issue tracker](https://github.com/poppycoderr/domain-driven-kit/issues).


### Breaking

- `ddk-seata-starter` is removed: it is no longer built or published, and `ddk-dependencies` no longer manages it or Seata. It was deprecated in 0.12.0; it had wiring tests only, Seata's runtime was never verified on Spring Boot 4, and global transactions go against the outbox and eventual consistency that DDK builds on. To keep using it, stay on the latest 0.12.x of `ddk-seata-starter`, today 0.12.1, and declare its version yourself, or copy its three classes (`DdkSeataAutoConfiguration`, `DdkSeataProperties`, `XidPropagationInterceptor`) into your project together with `seata-spring-boot-starter`
- `EnumMapper.toEnum` throws `IllegalArgumentException` for a value that no constant of the enum has, naming the value, its type and the enum, instead of returning `null`. A `null` value still maps to `null`. Before, an aggregate loaded from a row with an unknown value got `null` in that field and failed somewhere else, or not at all. For a rolling upgrade this means: deploy the version that knows a new enum constant to every instance before anything writes its value. Values are compared with `equals`, so an `INT` column read as `Integer` does not match a `getValue()` that returns `Long`; that also fails now
- `com.ddk.core.mapper.ObjectMapper` is renamed to `BeanMapper`, so that it no longer shares its name with Jackson's `ObjectMapper`; a class that used both had to spell one of them out in full. The methods are unchanged. Replace the import and the type name in your converters: `implements ObjectMapper<Order, OrderPO>` becomes `implements BeanMapper<Order, OrderPO>`. `MapperProvider.lookup` and `GenericRepositoryImpl.toPo()` and `toEntity()` return `BeanMapper` now
- `Operator` is a final class instead of a record, so that 1.x can give it new properties, for example who acts on behalf of whom, without a breaking change: a record's canonical constructor and its deconstruction pattern are API, and one more component would break both. The constructor `Operator(id, name, tenantId)`, `of(...)`, `id()`, `name()`, `tenantId()`, `equals`, `hashCode` and `toString` stay as they were, so code that only creates and reads operators needs only a recompile. Code that deconstructs one, `if (o instanceof Operator(var id, var name, var tenantId))`, reads the accessors instead

### Added

- `ddk.event.consume.failures{group}`: how many times the longest failing RocketMQ queue of a consumer group has failed in a row. With orderly consumption, the default, a message that always fails holds up its queue without limit; the gauge keeps growing in that case, and from the tenth failure in a row the log entry is an error instead of a warning. The event starter's README lists the cases that fail every time

### Changed

- `ddk-mybatis-starter` logs a warning at startup when `ddk.mybatis.worker-id` and `ddk.mybatis.datacenter-id` are not both set. The derived snowflake identity comes from the MAC address and the process ID; in containers, where the process ID is usually 1, only 32 identities remain, and two of seven instances collide with a probability of about one half, which shows as a rare duplicate key on insert
- DDK is built against the patch releases Spring Boot 4.1.2, Spring AI 2.0.2, MyBatis-Plus 3.5.18.1, Hutool 5.8.48 and Lombok 1.18.48, and `ddk-dependencies` manages Spring Modulith 2.1.2, springdoc 3.2.0 and okio 3.18.2. Spring Modulith 2.1.2 marks a publication as failed or resubmitted only while it is not completed, so a completed publication can no longer be resubmitted by mistake; publications that really failed are resubmitted as before

### Fixed

- The cache starter's README states two limits it did not mention: an eviction that fails while Redis is unreachable leaves the old value in Redis until the L2 TTL ends it, so the L1 TTL bounds staleness only when the eviction reached Redis; and cache keys do not include the tenant, so with multi-tenancy the key has to carry it
- With `ddk.web.cors.allow-credentials=true`, startup now also fails for origin patterns whose host is only wildcards, such as `https://*`, `*://*` or `https://*:8080`. Only the literal `*` was rejected before, although the origins are applied as patterns, so these let any site call the API with the user's credentials. Patterns that fix the domain, such as `https://*.example.com`, still work
- The error contract in the API docs includes `429` with `RATE_LIMITED`, which `@RateLimit` answers with
- The cache's level 2 no longer falls back to JDK serialization when the Redis starter's allow-listed serializer is missing, for example because the application excluded the Redis starter's auto-configuration. It used to, silently: anyone who could write to Redis could then make the application instantiate any class, and the values were binary instead of JSON. It now builds the same allow-listed JSON serializer, trusting the application's packages, and logs a warning
- The Javadoc of `DomainEventPublisher` and the event starter's README said that every subscriber must use `@TransactionalEventListener(AFTER_COMMIT)`. Since the outbox, events are published after the write and before the commit, and the generated `AGENTS.md` already told the other half: work that must commit with the business, such as translating to an integration event, uses `@EventListener`. Both now give the two cases
- The concurrency starter's README states that the keys of `@Idempotent`, `@RateLimit` and `@AggregateLock` do not include the tenant, and shows how to add it

## [0.12.2] - 2026-11-13

A security release for the 0.12 line, with the same fix as 1.0.1. It fixes a way to inject SQL through the row-level data scope of `ddk-mybatis-starter` when group or owner ids are strings. Applications that set `ddk.mybatis.data-scope.numeric-group-id` or `numeric-owner-id` to `false` should upgrade. Nothing else changes, and nothing needs to change in the application. The advisory is [GHSA-9cw9-2935-ch77](https://github.com/poppycoderr/domain-driven-kit/security/advisories/GHSA-9cw9-2935-ch77).

### Security

- A string data scope id can no longer inject SQL. With string group or owner ids, the data scope condition doubled single quotes but kept backslashes, which MySQL treats as escapes by default: a group id ending in a backslash made the next group id SQL, and read the rows of every tenant. A string data scope id that contains a backslash or a control character is now rejected before any SQL runs; ids with single quotes still work. Numeric ids, the default, were not affected. Affects every release since 0.8.0

## [0.12.1] - 2026-11-11

A security release. It fixes two ways to inject SQL through `ddk-mybatis` and `ddk-mybatis-starter`: the sort field of a page query, and a string tenant id. Every application that accepts a `PageQuery` from a request should upgrade; applications with string tenant ids should upgrade too. Nothing else changes, and nothing needs to change in the application. The advisories are [GHSA-67m2-4mxv-mj3p](https://github.com/poppycoderr/domain-driven-kit/security/advisories/GHSA-67m2-4mxv-mj3p) and [GHSA-3wwm-gcpx-5ch7](https://github.com/poppycoderr/domain-driven-kit/security/advisories/GHSA-3wwm-gcpx-5ch7).

### Security

- A sort field of a page query can no longer inject SQL. `QueryParser` passed `Sort.sortField` to MyBatis-Plus's `orderBy`, which puts the column into `ORDER BY` as it is, so a controller that accepts a `PageQuery` in its request body let the caller run a subquery in the database. A sort field must now be an identifier (`[A-Za-z_][A-Za-z0-9_]*`); anything else fails with `VALIDATION_ERROR`, which the web starter answers with 400. Affects every release since the first one
- A string tenant id can no longer inject SQL. With `ddk.mybatis.tenant.numeric-id=false`, the tenant was written into the tenant condition without escaping, so a tenant id with a quote read the rows of every tenant. Tenant ids can come from a gateway header or the unsigned `ddk-event-tenant` message header. A string tenant id that contains a quote, a backslash or a control character is now rejected before any SQL runs. Numeric tenant ids, the default, were not affected

## [0.12.0] - 2026-11-10

The last minor release before 1.0. It carries out the decisions that the 1.0 freeze checklist left open, while a minor release may still break, so that 1.0 itself only freezes. A cancelled request is answered with 503 and `REQUEST_CANCELLED` instead of 500, the one breaking change. `ddk-db-starter` is tested on PostgreSQL and MySQL and is no longer experimental, and `ddk-seata-starter` is deprecated ahead of its removal in 1.0. Publication metrics are sampled in the background, so their cost no longer follows the scrape rate. Native images are verified for the Redis-backed starters, projections and the publication registry, projects generated on JDK 23 and later compile Lombok, an optional ArchGuard rule keeps configuration classes outside the layers to wiring, and every starter's README starts with a 30-second setup and ends with its common errors. The [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists the steps.

### Breaking

- A request whose thread is interrupted, which `AggregateLocks` and `@AggregateLock` report as `CancellationException` since 0.11.0, is answered by `BaseExceptionHandler` with 503 and the new error code `REQUEST_CANCELLED` instead of 500 and `SYSTEM_ERROR`. It happens, for example, when the application shuts down while a request waits for a lock: the request itself was fine and can be retried, usually on another instance, and it no longer counts as a server error in 5xx-by-code alerts on `SYSTEM_ERROR`. An MCP tool reports `REQUEST_CANCELLED` too. To keep the old response, declare an `@ExceptionHandler(CancellationException.class)` in your own `@RestControllerAdvice` that returns 500 with `ApiResponse.ofFail(CommonError.SYSTEM_ERROR)`

### Added

- Native images verified for the concurrency, Redis, cache and projection starters, and for listeners that run through Spring Modulith's JDBC publication registry: CI builds a second example, `ddk-example-inventory`, against Redis and smoke-tests it. [SUPPORT.md](./docs/SUPPORT.md#graalvm-native-images) lists what is checked
- `ddk-concurrency-starter` registers, ahead of time, the reflection that the key expressions of `@AggregateLock`, `@Idempotent` and `@RateLimit` need on a native image: the parameter types of the annotated methods, as for JSON binding. Applications no longer register them
- `ddk.event.publications.sample.age`, the seconds since the publication counts were last sampled, and the properties `ddk.event.metrics.publications.enabled` and `ddk.event.metrics.publications.interval`
- `CommonError.REQUEST_CANCELLED`, answered with 503, and a `503` response in the error contract that the web starter adds to the API docs
- `CommonArchRules.WIRING_CLASSES_ONLY_WIRE`, an optional rule: a `@Configuration` class outside the layers, which the layering rules exempt, may only declare `@Bean` methods or override supertype methods, and may not call a mapper of the infrastructure layer. Projects generated from the archetypes check it; existing projects can add it to their architecture test. The existing rules are unchanged

### Changed

- `ddk.event.publications` is sampled in the background instead of being counted on every scrape. Spring Modulith's `event_publication` table has no index on `status`, so each count scans the table; every scrape used to run four of them on every instance. A sample now runs every `ddk.event.metrics.publications.interval` (1 minute by default), so the database load no longer follows the scrape rate, and a value can be up to one interval old. A failed sample keeps the previous values; after three failed samples in a row the gauges report NaN. Metric names and tags are unchanged
- `ddk-db-starter` is no longer experimental. Its tests now run against PostgreSQL 17 and MySQL 8.4 as two data sources of one application: each source reaches its own database, the configured one is primary, and each transaction manager commits and rolls back only its own source. The 1.0 freeze covers it like the other starters

### Deprecated

- `ddk-seata-starter`. 1.0 removes it from `ddk-dependencies` and stops publishing it: it has wiring tests only, Seata's runtime is not verified on Spring Boot 4, and global transactions go against the outbox and eventual consistency that DDK builds on. Its auto-configuration logs a warning at startup. To keep using it, pin 0.12.x or copy its three classes into your project

### Fixed

- A native image that uses Spring Modulith's JDBC publication registry starts. The event starter wraps the event multicaster to check publications outside a transaction, and created that proxy class at runtime, which a native image cannot do; the class is now generated ahead of time
- The cache starter's local level works on a native image: it registers the Caffeine classes that its configuration builds, and the invalidation message it sends
- Projects generated from the archetypes compile Lombok annotations on JDK 23 and later. Since JDK 23, javac no longer runs annotation processors it finds on the classpath, so `@RequiredArgsConstructor` and the like did nothing and compilation failed with `variable ... not initialized in the default constructor`. The generated `pom.xml` now lists Lombok under the compiler's `annotationProcessorPaths`, and the archetype tests check it. In a project generated earlier, add the same `maven-compiler-plugin` configuration (see the archetype `pom.xml`); list any other annotation processor you use there too, because only the listed ones run

## [0.11.0] - 2026-11-10

Settling the contracts that 1.0 will freeze. COMPATIBILITY.md now names the data and wire formats a rolling upgrade depends on and what each kind of release may change on the platform, and drafts the 1.0 freeze checklist. Data that 0.10.0 wrote is read and written back the same way by tests, including the idempotency and rate-limit keys. Two behavior changes need attention when upgrading: the default scope of `@Idempotent` and `@RateLimit`, which changes their Redis keys, and cancellation while waiting for a lock. Projections converge in one more failure case and refresh right after the commit on MySQL, an application's cache invalidation publisher replaces DDK's, and `ddk-example-user` runs as a GraalVM native image in CI. The upgrade and the rollback were rehearsed with 0.10 and 0.11 instances side by side; the [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists the steps.

### Breaking

- The default scope of `@Idempotent` and `@RateLimit` names parameter types in full: `com.acme.OrderService#place(com.acme.PlaceOrderCommand)` instead of `...#place(PlaceOrderCommand)`. Overloads whose parameter types share a simple name, such as `submit(java.util.Date)` and `submit(java.sql.Date)`, used to share registrations and rate limits. The Redis keys change. For as long as old and new instances run side by side, they keep separate registrations and separate rate-limit quotas: a request registered by one version is not recognized as a duplicate by the other, and each version counts its own calls up to the limit. After the last old instance has stopped, a retry of a request that it registered still runs on the new version until that registration expires, at most one TTL later. Rolling back reads the old keys again, so registrations and counts that the old version wrote and that have not expired yet apply again. To keep the old keys, set `scope` on the annotation to the old value; the key stays the same only while the key prefix, the value of the `key` expression and, for `@RateLimit`, `limit` and `period` stay the same too
- `AggregateLocks` and `@AggregateLock` throw `CancellationException` when the thread is interrupted while it waits for a lock, and keep the interrupt flag; the action does not run. They used to throw `AggregateBusyException`, which the web starter answers with 409, so an operation cancelled during shutdown or by cancelling its task was reported as a conflict to retry. To migrate: code that caught `AggregateBusyException` to retry does not catch the cancellation, and should not retry it as if the lock were busy; a task that is cancelled ends with `CancellationException` and its thread stays interrupted. Through `BaseExceptionHandler` the request now gets 500 with `SYSTEM_ERROR`. An application that prefers 503 adds its own `@ExceptionHandler(CancellationException.class)` returning `ApiResponse.ofFail(CommonError.SYSTEM_ERROR)` with that status

### Added

- GraalVM native images, verified module by module: `ddk-mybatis-starter` registers the reflection that MyBatis-Plus and the default snowflake ID generator need, and CI builds `ddk-example-user` as a native image and smoke-tests it. `ddk-core`, `ddk-mybatis`, the web, MyBatis and MCP starters, and in-application domain events are verified; [SUPPORT.md](./docs/SUPPORT.md#graalvm-native-images) lists the rest

### Changed

- The three projection gauges (`ddk.projection.pending`, `failing`, `oldest.age`) share one scan of the pending table per scrape instead of three, reused for a second. With a backlog of one million marks the scrape cost on MySQL 8.4 dropped from about 1.75 s to about 0.5 s

### Fixed

- Projections converge when a refresh writes after losing its claim and then fails, for example when an external write went through but its response was lost. The failure used to release the claim without marking the entry again, so the read model could keep the stale snapshot with no mark left. Now any acknowledgement or failure from a worker that no longer owns the mark leaves a mark behind; a mark that still exists only gets a new generation, which keeps the attempts and back-off of the worker that holds it
- On MySQL, a projection refresh starts right after the commit, instead of sometimes waiting for the next sweep (30 s by default). The pending table stores `available_at` without fractional seconds, and MySQL rounds them on insert, so a mark written in the second half of a second was due only in the next second and the wake-up after the commit did not see it. Marks are now written due at the start of their second. H2 and PostgreSQL were not affected
- An application's own `CacheInvalidationPublisher` replaces the Redis one without failing startup. The Redis listener container used to require DDK's internal publisher, so a replacement made the context fail when Redis was present and a cache used its local level. DDK now subscribes to its channel only when it also publishes on it

## [0.10.0] - 2026-10-22

Getting ready to freeze 1.0. DDK now publishes under its own Maven namespace, `com.domaindrivenkit`, which Maven Central can verify. Java packages stay `com.ddk.*`, so upgrading changes build files, not code. Auto-configurations follow one naming rule, and their `@Bean` methods are no longer public API. `ddk-core` stops bringing Hutool along. Release artifacts carry build provenance, and a `central` profile signs and bundles a release for Maven Central, where 0.10.0 itself was published. CI runs in named stages and fails when a test is skipped. The [upgrade guide](https://domaindrivenkit.com/ddk/upgrade) lists the steps from 0.9.

### Breaking

- The Maven groupId changes from `com.ddk` to `com.domaindrivenkit`, a namespace that DDK owns through its domain and that Maven Central can verify. Artifact IDs and Java packages (`com.ddk.*`) stay the same, so only build files change: the BOM import, every DDK dependency and `-DarchetypeGroupId`. `scripts/ddk.sh` reads the groupId of the version it installs, so older releases keep working with it
- Three auto-configurations take the `Ddk` prefix like the other fourteen: `MybatisPlusAutoConfiguration` is now `DdkMybatisAutoConfiguration` (it shared its simple name with MyBatis-Plus's own), `WebAutoConfiguration` is now `DdkWebAutoConfiguration` and `WebOpenApiAutoConfiguration` is now `DdkWebOpenApiAutoConfiguration`. Update `spring.autoconfigure.exclude` entries and tests that name them
- `@Bean` methods of the cache, event, MyBatis, Redis and web auto-configurations are package-private, as in the other starters. The container calls them; an application that called one directly creates the object itself or injects the bean

### Added

- Release artifacts carry SLSA build provenance attestations. `gh attestation verify <jar> --repo poppycoderr/domain-driven-kit` checks that a jar or the BOM was built from this repository by the release workflow for that tag

### Changed

- An event skipped because its version is not in the consumer's contract is logged at WARN only the first time per consumer and version, then at DEBUG. While v1 and v2 are published side by side, a consumer that only knows v1 no longer logs a warning for every v2 message
- `ddk-core` no longer brings Hutool in transitively; it never used it. `ddk-mybatis` and `ddk-mybatis-starter`, which do, declare `hutool-core` themselves. An application that uses Hutool directly and got it only through `ddk-core` declares it itself

## [0.9.0] - 2026-10-21

Reliability and the production path. Projections converge when refreshes overlap, `@Idempotent` releases only its own registration, idempotent event consumers have a stable identity, and the four-layer rule keeps application services off infrastructure. Background work carries its tenant: projection marks, integration events, `@Async` tasks. Projections and event publications get operations: failure lists, retries, metrics and scheduled maintenance. `ddk-mall` recovers lost payments and has a `secure` profile. Upgrading from 0.8 takes a few steps, all listed in the [upgrade guide](https://domaindrivenkit.com/ddk/upgrade).

### Breaking

- `LAYERED_ARCHITECTURE_RULE` no longer lets application services reference infrastructure classes. The four-layer documentation always said that infrastructure only implements domain ports; the rule now agrees, as the three-layer rule already did. Depend on the domain port instead. Wiring that has to name an implementation goes into a `@Configuration` class outside the layers, which both layering rules now exempt
- `Projections` is now an interface; the implementation moved to the starter's `internal` package. Its public constructor took `internal` types, so no application could call it without breaking the internal-package rule. Injecting `Projections` is unchanged, a test can stub it without a mocking library, and an application bean of the type replaces the starter's

### Added

- `DdkContainers.elasticsearch()` in `ddk-test`: a single-node Elasticsearch 9 without authentication, for integration tests
- `ddk-mall` can keep its order search read model in Elasticsearch (`search` profile). The projection, the API and the MCP tool are unchanged; only the implementation of the `OrderSearchIndex` port is swapped
- `IntegrationEventConsumer.contract()` and `EventContract`: a consumer declares the event type and versions it understands. Messages of another type are not given to it, and messages of another version are skipped with a warning, or rejected for redelivery, before their payload is decoded. Without a declaration nothing changes. `ddk-mall`'s consumers declare their contracts
- Projections in multi-tenant applications: a mark records the tenant of the current `OperatorContext`, and the worker refreshes it as the system operator `ddk-projection` in that tenant, also after a restart or on another instance. An ID that is only unique within a tenant no longer shares one mark across tenants. A mark without a tenant still fails against `ddk-mybatis-starter`'s tenant interceptor and is retried, instead of reading every tenant's data
- Tenants for integration events: `@IntegrationEvent(tenant = "...")` names the accessor whose value is sent in the `ddk-event-tenant` header, and a consumer whose `runInEventTenant()` returns `true` handles the event, including its inbox registration, as the system operator `ddk-event` in that tenant. A message without the header fails instead of running without a tenant. Consumers that do not opt in are unchanged
- `ddk-job-starter` and `ddk-mcp-starter` document how their entry points get an operator and tenant: a scheduled job runs each tenant through `OperatorContext.runAs` as a system operator; an MCP tool on the default synchronous, streamable server sees the operator that the HTTP filter set, which a new test pins
- Projection operations: `Projections.failures(name, limit)` lists marks that keep failing with their last error, and `Projections.retryFailed(name)` retries them at once. With Micrometer present the starter publishes `ddk.projection.refresh` (timer by outcome) and the `ddk.projection.pending`, `ddk.projection.failing` and `ddk.projection.oldest.age` gauges
- Event maintenance (`ddk.event.maintenance.enabled`, off by default): on a schedule, resubmits failed publications through Spring Modulith, deletes old completed publications and purges old inbox records, under a ShedLock lock when the application has a `LockProvider`. With Micrometer present, `ddk.event.publications{status}` counts publications by status
- `ddk-mall` recovers payments whose outcome was lost: the attempt is committed before the channel is called, settlement runs in its own transaction and refunds when the order was cancelled meanwhile, and `ReconcilePaymentsJob` queries the channel for payments that were charged but never settled. `PaymentChannel` gains `query`; the simulated channel keeps an in-memory ledger
- `ddk-mall` has a `secure` profile: requests need a login, the customer comes from the authenticated user instead of the `X-Customer-Id` header, rebuilds, stock changes and actuator are for the support role, and an MCP tool's `customerId` argument must be the signed-in customer unless support is calling. The default profile stays an open development mode
- `CommonArchRules.domainMustNotDependOn(String...)`: the domain purity rule with packages of your own added, such as an internal SDK

### Changed

- The default scope of `@Idempotent` and `@RateLimit` is now the full class name, method name and parameter types (`com.acme.OrderService#place(PlaceOrderCommand)`) instead of `OrderService.place`, so classes with the same simple name and overloaded methods no longer share registrations or quotas. The Redis keys change accordingly: during a deployment, a request registered under the old key is not recognised as a duplicate by the new version for up to one TTL, and rate-limit windows start afresh. Set `scope` explicitly to keep a key stable
- `scripts/ddk.sh` installs the latest release (`vX.Y.Z` tag) by default instead of `main`. Set `DDK_REF=main` for the development line
- `ddk-projection-starter` changes its pending table: new columns `tenant_id`, `generation`, `claim_token` and `claimed_until`, and a primary key that includes the tenant. Because the primary key changes, a 0.8 table is upgraded by copying it into the new structure; existing marks are kept and count as having no tenant. With `initialize-schema=true` this happens at startup; with `initialize-schema=false` the application now fails at startup, printing the statements, when the table is missing or has the 0.8 structure. Upgrade with the 0.8 instances stopped, or rebuild the projection afterwards. An upgrade that stops halfway leaves `<table>_upgrade` behind, and the next start finishes it from there instead of leaving its marks unprocessed. Invalid settings (batch size below 1, non-positive durations, `retry-delay` above `max-retry-delay`) also fail at startup
- `ddk-projection-starter` creates an index on `available_at` for the sweep that picks due marks. With `initialize-schema=true` it is added to existing tables at startup; with `initialize-schema=false` a missing index is logged with the statement to run
- An idempotent integration event consumer that Spring proxies (for example because `handle` is `@Transactional`) is now recorded in the inbox under its own class name instead of the proxy's generated name. Events it handled before the upgrade and that are redelivered afterwards are handled again; override `consumerId()` with the old name (`Name$$SpringCGLIB$$0`) if that matters during the upgrade

### Fixed

- `OperatorContext` did not follow work onto other threads: `@Async` methods and tasks on Spring Boot's executors ran without an operator, so in a multi-tenant application their first statement failed. `ddk-core` now registers a Micrometer context-propagation accessor for it, so the `ContextPropagatingTaskDecorator` that `ddk-tracer-starter` registers carries the operator, tenant included, and restores the thread afterwards
- `@Idempotent` released registrations by key only: a call that ran past the TTL and then failed deleted the registration of a newer call with the same key, letting a third one in. Each registration now stores its own token and is removed with a compare-and-delete. A failure to remove it no longer replaces the method's exception
- Projections could keep a stale read-model entry with nothing left to correct it when two instances refreshed the same entry: a worker that read old state and finished last overwrote the newer state, and its acknowledgement removed nothing but also changed nothing. Marks also restarted at version 1 after deletion, so an old acknowledgement could delete a newer mark. Each mark now has a generation that is never reused and is claimed with a lease (`ddk.projection.lease-time`); a worker whose acknowledgement misses marks the entry again, so the read model always converges
- Idempotent integration event consumers in one group were told apart by their simple class name. Two classes with the same simple name shared one inbox identity, so the second skipped every event the first had handled. `IntegrationEventConsumer.consumerId()` now names a consumer explicitly, and identities that clash within a group fail at startup. Consumers without a clash keep their identity, so existing inbox records stay valid
- `scripts/ddk.sh` reused any earlier installation, so a changed `DDK_REF` or a newer commit on the same ref was never installed. It now records the ref, commit and version it installed in `~/.ddk/installed` and reuses an installation only when all three still match and the archetypes are in the local repository
- `DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS` did not cover Jackson 3 (`tools.jackson..`), the Jackson that Spring Boot 4 uses, so domain classes could depend on it unnoticed
- The four-layer template advised `AFTER_COMMIT` for every domain event subscriber, including work that must happen with the business change. The `ddk-add-domain-event` skill now chooses by purpose: `@EventListener` inside the transaction for integration messages and read-model marks, `AFTER_COMMIT` only for notifications that may be lost, an integration event for work that must complete

## [0.8.0] - 2026-10-10

The query side: read models that are refreshed from the write model and can be rebuilt, and row-level data scope on top of multi-tenancy. `ddk-mall` uses the first for order search.

### Added

- `ddk-mall` searches orders through a read model built on `ddk-projection-starter`: a wide table refreshed after each order change, rebuildable through an endpoint, and exposed as the `search_orders` MCP tool
- `ddk-projection-starter`: read models that follow the write model. `Projections.markDirty(name, id)` records a changed entry in the caller's transaction; after the commit a `Projection` bean regenerates that entry from the current state of the write model. Failures are retried with a growing delay, repeated marks are coalesced, a change during a refresh is never lost, and `Projections.rebuild(name)` refreshes everything. Works on MySQL, PostgreSQL and H2
- Row-level data scope in `ddk-mybatis-starter` (`ddk.mybatis.data-scope.*`): queries, updates and deletes on the listed tables are narrowed to what the current operator may see, by group column (`dept_id`), by creator column (`create_by`), or both. The application answers one question through a `DataScopeResolver` bean: what is this operator's `DataScope`. Like multi-tenancy it fails closed: a statement on a scoped table without an operator throws. Off by default

### Changed

- `MybatisPlusAutoConfiguration.mybatisPlusInterceptor` takes an additional `ObjectProvider<DataScopeResolver>`. It is a bean method that Spring calls; code that invoked it directly needs the extra argument

## [0.7.0] - 2026-10-09

Two mistakes that used to pass silently now fail where they are made: publishing an integration event outside a transaction, and taking an aggregate lock inside one. Both can be switched back to a warning. Scheduled jobs no longer need Redis in a single-instance environment.

### Breaking

- Acquiring an aggregate lock inside a transaction now throws `IllegalStateException`, through `AggregateLocks` and `@AggregateLock` alike. Such a lock is released before the transaction commits, so the next holder reads data from before the commit; nothing reported it. Re-entering a lock the thread already holds is not affected. Set `ddk.concurrency.lock.inside-transaction=warn` or `ignore` to keep the old behaviour. `AggregateLocks` built with the existing four-argument constructor does not check
- Publishing an integration event outside a transaction now throws `IllegalStateException`. Such an event was never delivered, and with Spring Modulith it left an incomplete publication record behind, all without a word in the log. The check runs before the event is recorded. Set `ddk.event.outside-transaction=warn` or `ignore` to keep an application running while its publishing code is fixed

### Added

- `ddk.job.lock.store=local` keeps scheduled job locks in the memory of the current process, so jobs with `@SchedulerLock` run in an environment without Redis. Single instance only, and never chosen automatically

## [0.6.0] - 2026-10-09

Both sides of integration events: declared consumers join the publishing side, and the trace follows an event from the request that caused it to the handler that processes it. `ddk-mall`, a reference application with three bounded contexts, uses every starter side by side; building it surfaced the fixes below.

### Added

- `ddk-examples/ddk-mall`: a reference application with order, inventory and payment contexts in one modular monolith. It has the order context (an aggregate with a child table, Flyway migrations, audit fields), the inventory context (reservations under per-SKU locks), their integration through the outbox and RocketMQ with idempotent consumers, and the payment context (a simulated channel, refunds when a payment crosses a cancellation) with a scheduled job that closes unpaid orders, and a read side with cached products and stock, API docs grouped by context MCP tools for a support agent, and traces and metrics exported over OTLP to a one-container observability backend, tested end to end on MySQL, Redis and RocketMQ containers
- Consuming integration events in `ddk-event-starter`: declare an `IntegrationEventConsumer` bean and DDK subscribes to RocketMQ (orderly by default), decodes the payload, exposes the contract headers as `ReceivedEvent` and can deduplicate through the inbox. `ddk.event.local-delivery.enabled` delivers in-process for development, and `IntegrationEventDispatcher` lets listeners of other brokers reuse the same handling
- Integration events carry the trace: `ddk-event-starter` observes publishing and consuming (`ddk.event.publish`, `ddk.event.consume`), writes the trace context into the message headers and continues from it on the consuming side, over RocketMQ and local delivery alike. `ddk-tracer-starter` registers a `ContextPropagatingTaskDecorator` (`ddk.tracer.async-propagation.enabled`) so the trace reaches `@Async` methods and the post-commit event delivery
- `AggregateLocks.executeAll(type, ids, action)` locks several aggregates of one type in a fixed order, so two operations that need the same aggregates cannot deadlock on each other
- `GenericRepositoryImpl` has extension points for aggregates stored in a root table plus child tables: `afterInsert`, `afterUpdate`, `afterLoad` and `beforeRemove` run around the root table's reads and writes in the same transaction

### Fixed

- Numbers in error messages were written with grouping separators: an order ID `1234567` in `订单不存在：{0}` came out as `1,234,567`, which nobody can search for. `ErrorCode.getMessage(args)` now writes numbers as they are; a placeholder with an explicit format such as `{0,number,#,##0.00}` is still honoured
- Trace export failed at runtime (`NoSuchMethodError: okio.Okio.socket`) in applications that use RocketMQ and the tracer starter together: `rocketmq-client` brings an old okio that Maven preferred over the one the OpenTelemetry exporter's OkHttp needs. The BOM now manages okio to the version OkHttp 5 requires
- The Redis starter failed the application at startup when no `RedisConnectionFactory` existed, for example with Spring Boot's Redis auto-configuration excluded for a local profile. This also defeated the cache starter's local-only fallback. The `redisTemplate` bean is now created lazily, so the application starts and only using the template without a connection fails
- The event starter's documentation claimed that events with the same key keep their order. A key only puts them in the same partition or queue; delivery after commit is concurrent by default and can send them out of order. The README now explains this and how to get ordered delivery

## [0.5.0] - 2026-10-03

One operator context for cross-cutting persistence concerns: audit fields and fail-closed multi-tenancy in the MyBatis starter, set per request by the web starter. ArchGuard fix hints are now available in English.

### Added

- `Operator` and `OperatorContext` in `ddk-core` (`com.ddk.core.context`): who is acting and for which tenant, with `runAs` / `callAs` that restore the previous value and `wrap` to carry the operator to another thread
- The web starter sets `OperatorContext` for each request when the application declares an `OperatorResolver` bean
- The MyBatis starter fills `createBy` and `updateBy` from the operator (`String` or `Long` fields), next to `createTime` and `updateTime`
- Multi-tenancy in the MyBatis starter (`ddk.mybatis.tenant.enabled=true`): every statement gets the tenant condition from `OperatorContext`, and a statement without a tenant fails instead of reading all tenants; `ignore-tables` and MyBatis-Plus's `@InterceptorIgnore` are the exemptions
- ArchGuard fix hints are available in English and Chinese. The language follows the JVM's default locale and can be set with the system property `ddk.archguard.language` (`en` or `zh`)

### Changed

- The reasons attached to the rules in `CommonArchRules` (the `because` clauses shown in reports) are now in English

## [0.4.1] - 2026-10-03

### Fixed

- The ArchGuard report named the wrong class for a violation inside a constructor or static initializer: it reported the class being depended on instead of the class that contains the violation

## [0.4.0] - 2026-10-02

Middleware integrations with domain semantics: aggregate locks, duplicate-submit protection and rate limits on Redisson, scheduled jobs that run on one instance, the error contract in OpenAPI docs, Flyway migrations in generated projects, and `ddk-test` for domain assertions and container presets.

### Added

- `ddk-concurrency-starter`: `@AggregateLock` holds a Redisson lock per aggregate instance around the method's transaction, `@Idempotent` rejects a request key that was already submitted, and `AggregateLocks` is the programmatic entry point
- `@RateLimit` in `ddk-concurrency-starter` gives each key, such as a user or tenant, a budget of calls per period shared by all instances; over the limit it throws `RateLimitedException` (`RATE_LIMITED`), which the web starter maps to 429
- `AggregateBusyException` (`AGGREGATE_BUSY`) and `DuplicateRequestException` (`DUPLICATE_REQUEST`) in `ddk-core`; the web starter maps both to 409 Conflict
- The web starter documents the error contract when springdoc is on the classpath: every operation gets 400 / 409 / 500 responses with the failed `ApiResponse` body, and `components.schemas.ErrorCode` lists `CommonError` plus every `ErrorCode` enum in the application's packages with its message. `ddk.web.openapi=false` turns it off. The BOM manages springdoc 3.1; the user example serves Swagger UI
- `ddk-test`: `DdkAssertions` for aggregates (`hasRaisedExactly`, `hasRaised`, `hasRaisedNoEvents`) and rejected operations (`assertThatRejected(...).withCode(...)`), and `DdkContainers` presets for Redis, MySQL and RocketMQ. Generated projects and the example depend on it with test scope
- `ddk-job-starter`: turns on `@Scheduled` and wires ShedLock with a Redis lock, so a job marked `@SchedulerLock` runs on one instance at a time; defaults under `ddk.job.lock.*`. The optional rule `CommonArchRules.SCHEDULED_JOBS_MUST_BE_LOCKED` fails the build when a `@Scheduled` method has no `@SchedulerLock`
- `CommonArchRules.SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER` keeps `@Scheduled` and `@XxlJob` methods in the adapter layer, so scheduled jobs reach the domain only through application services; generated projects and the example check it

### Changed

- Generated projects and the user example manage their schema with Flyway (`spring-boot-starter-flyway`, scripts in `src/main/resources/db/migration`) instead of `schema.sql`; the generated `AGENTS.md` and skills tell agents to add a new migration per schema change

## [0.3.0] - 2026-10-01

Reliable domain events: a transactional outbox on Spring Modulith's event publication registry, delivery to Kafka, RocketMQ, AMQP and JMS, event contracts, and idempotent consumers. The repository contract now reports optimistic-lock conflicts.

### Added

- `@IntegrationEvent` in `com.ddk.core.domain` marks domain events for delivery outside the process and names their target and message key, without framework annotations in the domain layer
- `ddk-event-starter` hands `@IntegrationEvent` events to Spring Modulith's event externalization when it is on the classpath, so they are recorded in the business transaction and delivered after commit; the BOM manages Spring Modulith 2.1
- `@IntegrationEvent(id = ...)` puts the event's own identifier into the `ddk-event-id` message header, so it stays stable across resubmissions
- `@IntegrationEvent(type, version)` and the `ddk-event-type` / `ddk-event-version` headers give each integration event a stable contract name and version
- The event starter verifies `@IntegrationEvent` declarations at startup (accessors, version, duplicate contracts) instead of failing at delivery time
- The event starter delivers `@IntegrationEvent` events to RocketMQ when `rocketmq-client` is on the classpath and a `DefaultMQProducer` exists or `ddk.event.rocketmq.name-server` is set: `topic:tag` targets, per-key queue ordering, contract headers as user properties; the BOM manages the client version
- `IdempotentConsumer` (`ddk.event.inbox.enabled=true`) runs a handler once per consumer and message ID, registering the message in the handler's transaction behind a savepoint
- `ConcurrentUpdateException` (`CONCURRENT_UPDATE`), which the web starter maps to 409 Conflict
- `IdentifierJacksonModule` writes typed identifiers such as `UserId` as their raw value and reads them back through the subclass's `of(...)` factory; the web and event starters register it. Without it Jackson wrote identifiers as `{}`, so a serialized domain event lost its IDs
- `GenericRepositoryImpl` accepts typed identifiers such as `UserId` and unwraps them to key values; the example and archetype skills use `GenericRepository<User, UserId>`

### Fixed

- `GenericRepositoryImpl.update` silently ignored an optimistic-lock conflict or a removed row and still published the aggregate's domain events; it now throws `ConcurrentUpdateException` and publishes nothing
- `updateAll` checks each row's version instead of a batch update that cannot report per-row conflicts


## [0.2.0] - 2026-09-18

AI collaboration: guardrails for coding agents in generated projects, actionable architecture reports, and use cases as MCP tools.

### Added

- Generated projects ship `AGENTS.md` and `CLAUDE.md` describing layers, conventions and the `mvn verify` gate for AI coding agents
- Claude Code Skills in generated projects: `ddk-add-aggregate`, `ddk-add-use-case` and `ddk-add-domain-event` for the four-layer template, `ddk-add-feature` for the three-layer template
- Generated projects include `spring-boot-starter-webmvc-test` for MockMvc tests
- `AGENTS.md` and `CLAUDE.md` for contributors to DDK itself
- `ddk-mcp-starter`: exposes application use cases as MCP tools on top of Spring AI 2.0, with streamable HTTP by default, Bean Validation on tool arguments, error-coded tool errors, hidden internals for unexpected exceptions and an audit log line per call
- `CommonArchRules.MCP_TOOLS_MUST_RESIDE_IN_ADAPTER` keeps `@McpTool` methods in the adapter layer
- The user example exposes `register_user`, `get_user` and `disable_user` as MCP tools
- `ArchGuard.check` evaluates all architecture rules at once and writes `target/archguard/violations.json` and `violations.md`, each violation with its rule, class and a concrete fix; generated projects and the example use it

### Changed

- Generated projects and the example check architecture in one `ArchitectureTest.architectureIsRespected()` through `ArchGuard.check`, instead of one test per rule
- The planned `ddk-ai-starter` is dropped: chat client configuration, structured output and token usage metrics are built into Spring AI 2.0

### Fixed

- `scripts/ddk.sh` installs `X.Y.Z` instead of the snapshot version when `DDK_REF` names a release tag such as `v0.1.0`

## [0.1.0] - 2026-09-17

The first release: the DDD foundation on a Spring Boot 4.1 baseline.

### Added

- Domain model primitives in `com.ddk.core.domain`: `Identifier`, `ValueObject`, `Entity`, `AggregateRoot`, `DomainEvent`, `DomainEventPublisher`, `Specification`, with a framework-free domain package enforced by tests
- `GenericRepository` backed by MyBatis-Plus, with Entity ↔ PO mappers that fail at startup when missing or duplicated, and optimistic locking through `AggregateRoot.version()`
- Starters under a unified `ddk.*` namespace: web, MyBatis, domain events, Redis, two-level cache, named data sources, tracing, Seata and ArchGuard
- `ddk-cache-starter`: Caffeine (L1) + Redis (L2) with cross-instance invalidation, Redis failure fallback, TTL jitter and Micrometer metrics
- `ddk-redis-starter`: a JSON `RedisTemplate` whose deserialization only accepts allow-listed packages
- `ddk-archguard-starter`: three- and four-layer ArchUnit rules, domain purity rules, and `DDK_INTERNALS_MUST_NOT_BE_USED`
- Three- and four-layer Maven archetypes, and the runnable `ddk-example-user` application
- `scripts/ddk.sh` to install DDK locally and generate projects in one command
- Null-safety: every package in `ddk-core`, `ddk-mybatis` and the starters is `@NullMarked` with JSpecify, and NullAway checks it at compile time
- Javadoc and sources jars for every module, built by the `release` profile in CI and attached to GitHub Releases; `internal` packages are left out of the Javadoc
- Quality gates in `mvn verify`: Spotless checks and per-module JaCoCo minimums (70% lines, 50% branches); CI on Java 21 and 25

### Changed

- Baseline is Spring Boot 4.1, Spring Framework 7 and Jackson 3
- `ddk-web-starter` contributes Jackson defaults through `JsonMapperBuilderCustomizer` and serializes `Long` as a string
- `ddk-tracer-starter` builds on `spring-boot-starter-opentelemetry` instead of the whole actuator
- `Entity.id()`, `AggregateRoot.version()` and `ApiResponse` data are declared `@Nullable`; `AbstractException.getArgs()` returns an empty array instead of `null`
- The Redis level of the two-level cache writes synchronously, because Spring Data Redis 4 writes asynchronously by default and that let stale values flow back into L1

### Removed

- `RedisUtil`; inject `RedisTemplate<String, Object>` directly

### Internal

Starter implementation classes live in `com.ddk.<starter>.starter.internal` packages and are not public API: `CacheInvalidationListener`, `CacheInvalidationMessage`, `RedisCacheInvalidationPublisher`, `MicrometerCacheMetrics`, `JitteredTtlFunction`, `SpringDomainEventPublisher` and `TraceIdResponseFilter`. Generated projects check this with `DDK_INTERNALS_MUST_NOT_BE_USED`.
- The springdoc dependency from `ddk-web-starter`; add it in the application when API docs are needed

[Unreleased]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.3.2...HEAD
[1.3.2]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.3.1...v1.3.2
[1.3.1]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.3.0...v1.3.1
[1.3.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.0.1...v1.1.0
[1.0.1]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v1.0.0-RC1...v1.0.0
[1.0.0-RC1]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.12.1...v1.0.0-RC1
[0.12.2]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.12.1...v0.12.2
[0.12.1]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.12.0...v0.12.1
[0.12.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.11.0...v0.12.0
[0.11.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.10.0...v0.11.0
[0.10.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.9.0...v0.10.0
[0.9.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.8.0...v0.9.0
[0.8.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.7.0...v0.8.0
[0.7.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.4.1...v0.5.0
[0.4.1]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.4.0...v0.4.1
[0.4.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/poppycoderr/domain-driven-kit/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/poppycoderr/domain-driven-kit/releases/tag/v0.1.0
