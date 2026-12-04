# DDK Roadmap

[简体中文](./ROADMAP.zh-CN.md)

<p align="center">
  <img src="./assets/diagrams/ddk-roadmap.en.svg" alt="DDK roadmap" />
</p>

This roadmap has four parts: **what is supported today** and how well each part is verified, **the next release**, **the latest release**, and a **pool of candidates** without order or dates. What earlier releases delivered is summarized under [History](#history) and listed in full in the [changelog](./CHANGELOG.md).

## Positioning

> **DDK makes DDD executable in Spring Boot projects: domain building blocks out of the box, architecture rules enforced in CI, middleware integrated through domain semantics, and the same guardrails for humans and AI coding agents.**

Three observations decide what DDK does and does not do:

1. **Spring already covers modularity and event registries.** Spring Modulith 2 verifies module boundaries and ships a persistent event publication registry; jMolecules provides DDD concept annotations. DDK builds on Modulith's event publication registry and works alongside jMolecules, instead of rebuilding either.
2. **The mainstream stack in China lacks a DDD layer.** MyBatis-Plus, Redis, RocketMQ, Seata, XXL-Job and Nacos are an extremely common combination, yet almost nothing ties them to aggregates, repositories and domain events. DDK does this for the part closest to the domain, MyBatis-Plus, Redis and RocketMQ, and this is where it is most distinctive.
3. **AI coding agents need executable architecture constraints.** Tools like Claude Code and Codex write code fast and blur layers just as fast. A project with a predictable structure and rules that fail tests is naturally better suited to agent collaboration. DDK already has ArchGuard; turning it into the agent's feedback loop is the obvious next step.

```text
             ┌───────────────────────────── your business code ─────────────────────┐
             │   adapter  ──►  application  ──►  domain  ◄──  infrastructure        │
             └──────┬───────────────┬──────────────┬───────────────┬────────────────┘
                    │               │              │               │
  Guardrails   ArchGuard rules · AGENTS.md / Skills · generated projects ship architecture tests
  Domain       ddk-core: aggregates · value objects · domain events · specifications · repositories
  Reliability  outbox · idempotency · distributed locks · rate limits   ← keyed by aggregate / command
  Integration  MyBatis-Plus · Redis · RocketMQ (Kafka via Spring Modulith) · ShedLock · Elasticsearch
  AI           Spring AI · MCP: application services as tools, under the same validation; authorization is the application's
  Platform     Spring Boot 4 · Jackson 3 · JSpecify · virtual threads · OpenTelemetry
```

### Integration principles

Middleware integration is the fastest way to turn a toolkit into a kitchen sink. DDK only integrates where **domain semantics add value**:

| A thin wrapper (avoid) | What DDK should provide |
|---|---|
| A `RedisUtil` that forwards every `RedisTemplate` method | `@AggregateLock` keyed by aggregate ID, with lock failures mapped to business errors |
| Another `send()` wrapper around RocketMQ | Domain events delivered reliably through an outbox to RocketMQ / Kafka, with idempotent consumers |
| Registering the Elasticsearch client as a bean | Read models refreshed from the write model after commit, rebuildable on demand |
| Re-wrapping XXL-Job annotations | Scheduled jobs that only call application services, enforced by architecture rules |

Every starter must meet the same **starter contract** before it is merged:

- Configuration lives under `ddk.*`, and risky features are disabled by default
- User-defined beans win (`@ConditionalOnMissingBean`)
- `ApplicationContextRunner` wiring tests, plus Testcontainers integration tests for external middleware
- A dedicated docs page: what it does, where it does not fit, known issues
- Used by at least one example or archetype

## Support status

DDK has one version number, but its modules are not equally proven. Each one has one of these levels:

| Level | Meaning |
|---|---|
| **Verified** | Integration tests against the real database or middleware run in CI on every change |
| **In-process verified** | Tested end to end inside the JVM (MockMvc, an MCP client, H2); there is no external system to test against, or the external part is checked by hand |
| **Wiring only** | Auto-configuration and unit tests; the runtime behavior against the real system is not exercised |
| **Development only** | Meant for local runs and tests, never for production |

| Module | Level | Verified against | Known limits |
|---|---|---|---|
| `ddk-core` | Verified | Pure Java; domain purity checked by ArchUnit | |
| `ddk-mybatis` | Verified | H2; MySQL 8.4 through `ddk-mybatis-starter` and `ddk-mall` | |
| `ddk-test` | Verified | Testcontainers presets for MySQL, Redis, RocketMQ, Elasticsearch | |
| Web starter | In-process verified | MockMvc | |
| MyBatis starter (audit, tenancy, data scope) | Verified | H2, MySQL 8.4 | |
| Redis starter | Verified | Redis, through the cache starter's integration tests | |
| Cache starter | Verified | Redis | An eviction while Redis is unreachable leaves the old value in Redis until its TTL ends; keys do not include the tenant |
| Concurrency starter | Verified | Redis | Idempotency is per TTL window, not exactly-once |
| Job starter | Verified | Redis lock; in-process lock | |
| Event starter | Verified | H2, PostgreSQL 17, RocketMQ, Spring Modulith JDBC registry | Kafka, AMQP and JMS go through Modulith's own modules and are not tested by DDK; local delivery is development only |
| Projection starter | Verified | H2, MySQL 8.4, PostgreSQL 17; Elasticsearch through `ddk-mall` | No Elasticsearch-specific helpers; the `Projection` SPI is a preview in 1.0 |
| MCP starter | In-process verified | A real MCP client over streamable HTTP | Synchronous server only; authorization is the application's; a preview in 1.0 |
| ArchGuard starter | Verified | ArchUnit fixtures for every rule | |
| Tracer starter | Verified | Trace context across HTTP, threads and messages; export over OTLP to an OpenTelemetry Collector 0.162 | |
| DB starter (several data sources) | Verified | H2, PostgreSQL 17 and MySQL 8.4 side by side | Outbox, inbox and pending tables are atomic only with the data source of the business transaction |
| Archetypes (three and four layers) | Verified | Generated projects are built and tested in CI | |
| `ddk-mall` | Verified, as a reference | MySQL, Redis, RocketMQ, Elasticsearch | Simulated payment channel; demo users in the `secure` profile |

## Next release: 1.1

**Goal: what happens after a failure, and tenants carried all the way through.** Everything here is an addition: new types, properties and optional rules, so it fits a minor release. Planned on 2026-11-13 after the review that followed 1.0; the order is the order of work.

Already on `main`: page sorts limited to the columns of the PO, the consume failure gauge no longer stuck after a rebalance, and the installer taking releases from Maven Central.

- [x] **A way out for failing messages.** A limit on retries in orderly consumption, with a handler for what happens after it: keep waiting (the default) or park the message and move on. A limit on resubmitting failed publications. `IntegrationEventConsumer` is frozen, so the extension point comes as default methods
- [x] **Tenants all the way through.** Cache keys and the keys of `@Idempotent` and `@RateLimit` can include the tenant, off by default because key formats are part of the compatibility contract. `ddk-example-inventory` gets a tenant profile and a smoke path for it
- [x] **Operations.** An expiry index and batched cleanup for the processed message table; a projection's failure count no longer reset by a new mark; Grafana dashboards and a set of alert rules for the projection, event and cache metrics
- [x] **MCP write tools.** In the examples, write tools without idempotency of their own in the domain take a `requestId` and are `@Idempotent`, and audit logs carry the operator and tenant. The MCP starter is a preview, so this is not bound by the freeze
- [x] **Reproducible builds.** `project.build.outputTimestamp`, and a release check that compares the SHA-256 of the files on Maven Central and on the GitHub Release
- [x] **The tracer starter leaves preview.** A test that exports to an OTLP collector container in CI, the condition that COMPATIBILITY.md sets. The MCP starter stays a preview until the Spring AI support for the 2026-07-28 MCP revision settles; SUPPORT.md will name the MCP version CI uses
- [x] **Outside use.** Before 1.1 is released, at least one project outside this repository has run on 1.0.x and left a trial report. The maintainer starts one from the archetype; two design articles (the generation and token protocol of projections, and the defaults that fail where the mistake is made). The two articles are written; the trial report was waived by the maintainer on 2026-12-04 for lack of time, and the archetype was instead checked by an upgrade rehearsal of a 1.0.1 project, side by side and rolled back, on MySQL

Guardrails (context isolation rules, aggregate-level rules, a domain catalog) are planned for 1.2. An evaluation set for coding agents can run alongside 1.1, since it changes no library code.

## Latest release: 1.0

[1.0.0](https://github.com/poppycoderr/domain-driven-kit/releases/tag/v1.0.0), released on 2026-11-13. **Goal: freeze only what has been verified.** The contract in [COMPATIBILITY.md](./COMPATIBILITY.md) holds from now on: breaking changes only in a major release. What 1.0 froze, what stays a preview and what was decided for it is in the [freeze checklist](./COMPATIBILITY.md#10-freeze-checklist).

- [x] The verified core API and the support matrix above frozen; strict semantic versioning from now on. The MCP and tracer starters and the projection SPI stay previews
- [x] Before the freeze, in 1.0.0-RC1: `ddk-seata-starter` removed, `ObjectMapper` renamed to `BeanMapper`, `EnumMapper` rejecting unknown values, `Operator` a final class
- [x] A public candidate: 1.0.0-RC1 on Maven Central from 2026-11-11. The maintainer ended its period on 2026-11-13 without an outside trial, since DDK has few users so far and no published code changed after it
- [x] Context semantics on virtual threads: operator, trace, lock ordering, cancellation and pool reuse, not only "it starts"
- [x] GraalVM support declared per module, starting with a minimal example, instead of all starters at once: verified in CI with `ddk-example-user`, and with `ddk-example-inventory` for the Redis-backed starters, projections and the publication registry; listed in [SUPPORT.md](./SUPPORT.md#graalvm-native-images)
- [x] Known limits, rollback paths and maintenance responsibility written down: [SUPPORT.md](./SUPPORT.md), and a rollback section per release in the upgrade guide

## Candidate pool

No order and no dates. An item moves into a release when there is a concrete need for it.

| Candidate | Notes |
|---|---|
| Nacos (configuration) and Sentinel (traffic control) | Both come through Spring Cloud Alibaba, which follows Spring Cloud, which follows Spring Boot. On 2026-10-12 there was no GA Spring Cloud release for Spring Boot 4.1. Check the upstream compatibility range again when starting, and test the combination |
| S3-compatible object storage | File references as value objects; the domain never touches the SDK |
| Elasticsearch helpers for projections | Index management and alias switching on rebuild |
| One-command project creation and an online generator | `jbang ddk@poppycoderr new my-app`, a Spring Initializr-like page; after the installer's version selection has settled |
| Community | A design article per release after the two planned for 1.1; templates and `good first issue` landed in 0.12. Discussions open when questions outgrow issues; the maintainer decided not to open them for 1.1 |

## History

| Release | Theme |
|---|---|
| Foundation | Domain model primitives, generic repository, starters under `ddk.*`, archetypes, CI with coverage gates |
| 0.1 | Spring Boot 4.1 baseline, JSpecify nullness, first GitHub Release and the installer |
| 0.2 | AI collaboration: `AGENTS.md`, Claude Code Skills, machine-readable ArchGuard reports, the MCP starter |
| 0.3 | Reliable domain events: outbox through Spring Modulith, RocketMQ delivery, idempotent consumers, event contracts |
| 0.4 | Middleware: aggregate locks, idempotency and rate limits on Redisson, ShedLock jobs, Flyway in archetypes, documented error contracts, `ddk-test` |
| 0.5 | `OperatorContext`, audit fields, multi-tenancy that fails closed |
| 0.6 | `ddk-mall` reference application, event consumers, traces across messages |
| 0.7 | Fail-fast checks for locks and events inside or outside transactions, in-process job locks |
| 0.8 | Projections, row-level data scope |
| 0.9 | Reliability fixes from the October 2026 review, tenants in background work, projection and event operations, payment recovery and a secure profile in `ddk-mall`, an upgrade guide |
| 0.10 | Adoption and upgrades: the `com.domaindrivenkit` groupId, the public API and dependency review, release provenance and Central signing, CI in named stages |
| 0.11 | Contracts before the freeze: data and wire formats and the platform policy in COMPATIBILITY.md, fixtures of released data, an asserted upgrade and rollback rehearsal, a draft of the 1.0 freeze checklist |
| 0.12 | Decisions before the freeze: 503 `REQUEST_CANCELLED` for cancelled requests, the DB starter verified on real databases and the Seata starter deprecated, sampled publication metrics, native images for the Redis-backed starters, an optional wiring rule in ArchGuard, a 30-second start and common errors for every starter |
| 1.0 | The freeze: the verified API, configuration, data formats and platform under strict semantic versioning; the Seata starter removed, `BeanMapper`, `EnumMapper` rejecting unknown values, a final `Operator` |

## Non-goals

- No home-grown ORM, message broker or service registry; only integrations with domain meaning
- No reimplementation of what Spring Modulith already provides; interoperate first
- No event sourcing: domain events are for integration and decoupling, not for rebuilding state
- No low-code or code generation platform: only skeletons are generated, and business code is written by people (or agents) within the guardrails
- No AI features for the sake of hype: AI capabilities go through application services, under the same validation, permissions and architecture rules
