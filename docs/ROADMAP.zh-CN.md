# DDK 路线图

[English](./ROADMAP.md)

<p align="center">
  <img src="../assets/diagrams/ddk-roadmap.svg" alt="DDK roadmap" />
</p>

这份路线图分四部分：**现在支持什么**、各部分验证到什么程度；**下一个版本**；**最新版本**；以及没有顺序和日期的**候选池**。已发布版本做了什么，概要见[历史](#历史)，完整内容见 [CHANGELOG](../CHANGELOG.md)。

## 定位

> **DDK 让 Spring Boot 项目里的 DDD 可执行：领域模型开箱即用，架构规则跑在 CI 里，常用中间件按领域语义接入，人和 AI 编码代理都在同一套护栏里写代码。**

三个判断决定了 DDK 做什么、不做什么：

1. **Spring 官方已经覆盖了模块化与事件注册表。** Spring Modulith 2 提供了模块边界校验和持久化的事件发布注册表，jMolecules 提供了 DDD 概念注解。DDK 不重复造这些轮子：事件发布直接建立在 Modulith 的发布注册表上，和 jMolecules 也可以在同一个项目里并用。
2. **国内主流技术栈缺少 DDD 落地层。** MyBatis-Plus、Redis、RocketMQ、Seata、XXL-Job、Nacos 这套组合非常普遍，但几乎没有项目把它们和聚合、仓储、领域事件串成一套约定。DDK 串起其中离领域最近的部分：MyBatis-Plus、Redis 和 RocketMQ，这是它最有差异化的位置。
3. **AI 编码代理需要可执行的架构约束。** Claude Code、Codex 这类工具写代码很快，也很容易把分层写乱。结构可预测、规则能在测试里报错的项目，天然更适合交给代理协作。DDK 已经有 ArchGuard，把它做成代理的反馈回路是顺势而为。

```text
             ┌──────────────────────────── 你的业务代码 ────────────────────────────┐
             │   adapter  ──►  application  ──►  domain  ◄──  infrastructure        │
             └──────┬───────────────┬──────────────┬───────────────┬────────────────┘
                    │               │              │               │
  护栏        ArchGuard 规则 · AGENTS.md / Skills · 生成项目即带架构测试
  领域        ddk-core：聚合 · 值对象 · 领域事件 · 规约 · 仓储契约
  可靠性      Outbox · 幂等 · 分布式锁 · 限流          ← 按聚合 / 命令语义封装
  集成        MyBatis-Plus · Redis · RocketMQ（Kafka 经 Spring Modulith） · ShedLock · Elasticsearch
  AI          Spring AI · MCP：应用服务即工具，受同一套校验约束，授权由应用负责
  平台        Spring Boot 4 · Jackson 3 · JSpecify · 虚拟线程 · OpenTelemetry
```

### 集成原则

中间件集成最容易把项目做成「大而全」。DDK 只在**领域语义能带来价值**的地方接入：

| 只做薄封装的反例 | DDK 应该提供的 |
|---|---|
| `RedisUtil` 逐个方法转发 `RedisTemplate` | 以聚合 ID 为粒度的 `@AggregateLock`，锁失败映射成业务异常 |
| 给 RocketMQ 再包一层 `send()` | 领域事件经 Outbox 可靠投递到 RocketMQ / Kafka，消费端自带幂等 |
| 把 Elasticsearch 客户端注册成 Bean | 提交后从写模型刷新、可以随时重建的读模型 |
| 再封装一遍 XXL-Job 注解 | 定时任务只调用应用服务，被架构规则约束，不直接碰仓储 |

每个 starter 在合并前都要满足同一份 **Starter 契约**：

- 配置统一在 `ddk.*` 前缀下，有风险的能力默认关闭
- 使用方自定义 Bean 优先（`@ConditionalOnMissingBean`）
- `ApplicationContextRunner` 装配测试；涉及外部中间件的，用 Testcontainers 跑真实集成测试
- 文档站有独立页面：能做什么、不适用的场景、已知问题
- 至少被一个示例或 archetype 使用

## 支持状态

DDK 只有一个版本号，但各模块经受的验证并不一样。每个模块属于下面一个级别：

| 级别 | 含义 |
|---|---|
| **已验证** | 每次改动都在 CI 里对真实的数据库或中间件跑集成测试 |
| **进程内验证** | 在 JVM 内端到端测试（MockMvc、MCP 客户端、H2）；没有外部系统可测，或者外部部分只做过手工验证 |
| **仅装配** | 只有自动配置和单元测试，没有对真实系统验证运行时行为 |
| **仅开发** | 只用于本地运行和测试，不能用于生产 |

| 模块 | 级别 | 验证环境 | 已知限制 |
|---|---|---|---|
| `ddk-core` | 已验证 | 纯 Java；领域纯度由 ArchUnit 检查 | |
| `ddk-mybatis` | 已验证 | H2；经 `ddk-mybatis-starter` 和 `ddk-mall` 覆盖 MySQL 8.4 | |
| `ddk-test` | 已验证 | MySQL、Redis、RocketMQ、Elasticsearch 的 Testcontainers 预设 | |
| Web starter | 进程内验证 | MockMvc | |
| MyBatis starter（审计、多租户、数据权限） | 已验证 | H2、MySQL 8.4 | |
| Redis starter | 已验证 | Redis，经缓存 starter 的集成测试 | |
| Cache starter | 已验证 | Redis | Redis 不可用时执行的清除留下 Redis 里的旧值，直到它过期；key 默认不含租户，用 `ddk.cache.tenant-scoped` 打开 |
| Concurrency starter | 已验证 | Redis | 防重复提交按 TTL 窗口生效，不是恰好一次 |
| Job starter | 已验证 | Redis 锁；进程内锁 | |
| Event starter | 已验证 | H2、PostgreSQL 17、RocketMQ、Spring Modulith 的 JDBC 发布记录 | Kafka、AMQP、JMS 走 Modulith 自己的模块，DDK 没有测试；进程内转发仅开发 |
| Projection starter | 已验证 | H2、MySQL 8.4、PostgreSQL 17；Elasticsearch 经 `ddk-mall` | 没有 Elasticsearch 专用的辅助功能；`Projection` SPI 在 1.0 里是预览 |
| MCP starter | 进程内验证 | 真实 MCP 客户端，streamable HTTP | 只支持同步 server；授权由应用负责；1.0 里是预览 |
| ArchGuard starter | 已验证 | 每条规则都有 ArchUnit 正反例 | |
| Tracer starter | 已验证 | 跨 HTTP、线程和消息的链路上下文；经 OTLP 导出到 OpenTelemetry Collector 0.162 | |
| DB starter（多数据源） | 已验证 | H2；PostgreSQL 17 和 MySQL 8.4 同时作为两个数据源 | 发件箱、去重表、待刷新表只有和业务事务用同一个数据源时才是原子的 |
| Archetype（三层、四层） | 已验证 | 生成的项目在 CI 里构建和测试 | |
| `ddk-mall` | 已验证，作为参考实现 | MySQL、Redis、RocketMQ、Elasticsearch | 支付渠道是模拟的；`secure` profile 用演示用户 |

## 最新版本：1.3

[1.3.0](https://github.com/poppycoderr/domain-driven-kit/releases/tag/v1.3.0) 于 2026-12-20 发布。**目标：迁到 Spring Boot 4.2，赶在 4.1 的开源支持 2027-07-31 结束之前。** 从 1.2.x 升级时，把 Spring Boot 父 pom 和 DDK 版本一起改，不需要迁移。[1.3.2](https://github.com/poppycoderr/domain-driven-kit/releases/tag/v1.3.2) 修复任务 starter 所用 ShedLock 的安全问题，以及事件、投影和并发 starter 的缺陷，没有新功能。

- [x] **Spring Boot 4.2、Spring AI 2.1、Spring Modulith 2.2。** 用 1.2.0 原型生成的项目升级后测试照常通过，1.2.0 写下的数据照常读取
- [x] **保留 DDK 自己的重投上限。** 达到 `resubmit-max-attempts` 的发布仍停在 `FAILED`，已有的告警不受影响。Spring Modulith 2.2 的放弃策略是另一种选择，选用它的应用可以在 `ddk.event.publications` 里看到 `abandoned` 计数

MCP starter 仍是预览：Spring AI 2.1.1 的 MCP 服务端仍协商 2025-11-25，没有用上 2026-07-28 的修订。

## 下一步：1.4

**目标：收敛已有的内容。** 不新增 starter，也不加新功能。1.0 之后发现的缺陷都在已有功能里，大多在事件和投影 starter，其中几个只有在两个服务共用数据库、或者多个实例同时运行时才出现。没有日期。

- [x] **每种机制只留一份实现。** 启动时检查表结构的代码有两份，后台定时任务有三份，同一个缺陷要在每一份里各修一遍
- [x] **多服务、多实例的测试。** 两个服务共用一个数据库服务、批次被始终不成功的发布占满、同组有一个消费方失败、释放锁时 Redis 没有回应
- [x] **更清楚的事件 starter。** 内部按职责分开：发布、RocketMQ、去重、维护和指标。模块、公开 API 和配置项都不变
- [x] **更省事的发布。** 精简 README；用脚本更新文档里的版本号，并检查有没有漏改

Spring Boot、Spring AI、Spring Modulith 和 Java 留在当前的次版本线上，补丁版本照常跟进。

## 候选池

没有顺序，也没有日期。仓库之外有人提出需要，或者仓库之外的项目真的遇到，才把一项放进某个版本。

| 候选 | 说明 |
|---|---|
| Nacos（配置）与 Sentinel（流量控制） | 两者都经由 Spring Cloud Alibaba，它跟随 Spring Cloud，Spring Cloud 又跟随 Spring Boot。2026-12-23 查到 Spring Cloud 2026.0.1 已面向 Spring Boot 4.2，但最新的 Spring Cloud Alibaba 2025.1.0.0 仍基于面向 Spring Boot 4.0 的那一代 Spring Cloud。开始做时重新核对上游兼容范围，并做组合测试 |
| S3 兼容的对象存储 | 文件引用作为值对象，领域层不接触 SDK |
| 投影的 Elasticsearch 辅助功能 | 索引管理、重建时切换别名 |
| 一行命令创建项目、在线项目生成器 | `jbang ddk@poppycoderr new my-app`，类似 Spring Initializr 的页面；等安装脚本的版本选择稳定之后 |
| 领域目录 | 按上下文列出聚合、事件和表，由代码生成。2026-12-09 移出 1.2：代理不靠目录通过了所有评测任务，而这些任务都只有一个上下文。等有多上下文的评测任务显示代理因为不了解边界而失败时再做 |
| 社区 | 1.1 的两篇之后，每次发布配一篇设计文章；模板和 `good first issue` 已在 0.12 完成。提问多到 issue 装不下时再开 Discussions，维护者决定 1.1 不开 |

## 历史

| 版本 | 主题 |
|---|---|
| 基础层 | 领域模型基类、通用仓储、统一在 `ddk.*` 下的 starter、archetype、带覆盖率门槛的 CI |
| 0.1 | Spring Boot 4.1 基线、JSpecify 空安全、首个 GitHub Release 和安装脚本 |
| 0.2 | AI 协作：`AGENTS.md`、Claude Code Skills、代理可读的 ArchGuard 报告、MCP starter |
| 0.3 | 可靠领域事件：经 Spring Modulith 的发件箱、RocketMQ 投递、幂等消费、事件契约 |
| 0.4 | 中间件：基于 Redisson 的聚合锁、防重复提交和限流，ShedLock 定时任务，archetype 里的 Flyway，错误契约文档，`ddk-test` |
| 0.5 | `OperatorContext`、审计字段、取不到租户就失败的多租户 |
| 0.6 | `ddk-mall` 参考应用、事件消费方、跨消息的链路 |
| 0.7 | 锁和事件在事务内外用错时直接报错，进程内的任务锁 |
| 0.8 | 读模型投影、行级数据权限 |
| 0.9 | 2026 年 10 月评审的可靠性修复、后台工作的租户、投影与事件运维、`ddk-mall` 的支付对账与 secure profile、升级指南 |
| 0.10 | 可采用与可升级：groupId 改为 `com.domaindrivenkit`、公开 API 与依赖审查、发布来源证明与中央仓库签名、CI 分阶段 |
| 0.11 | 冻结前的契约：COMPATIBILITY 里的数据与传输格式和平台政策、已发布数据的 fixture、带断言的升级与回退演练、1.0 冻结清单草案 |
| 0.12 | 冻结前的决定：被取消的请求返回 503 `REQUEST_CANCELLED`，DB starter 在真实数据库上验证、Seata starter 弃用，事件指标后台采样，依赖 Redis 的 starter 支持原生镜像，ArchGuard 的可选装配规则，每个 starter 的 30 秒上手和常见错误 |
| 1.0 | 冻结：经过验证的 API、配置、数据格式和平台遵守严格的语义化版本；移除 Seata starter，`BeanMapper`，`EnumMapper` 拒绝未知值，`Operator` 改为 final 类 |
| 1.1 | 失败与租户：一直失败的消息和发布有了出口，缓存、防重和限流的 key 可以带上租户，去重表的到期索引，运维看板和告警规则，tracer starter 转正，可复现构建，编码代理评测集 |
| 1.2 | 上下文之间的护栏：每张表只由一个限界上下文映射的规则；根据编码代理评测的证据，不做聚合级规则和领域目录 |
| 1.3 | Spring Boot 4.2、Spring AI 2.1 和 Spring Modulith 2.2；事件发布的重投上限仍用 DDK 自己的实现 |

## 明确不做

- 不自研 ORM、消息中间件或注册中心，只做与领域语义相关的集成
- 不重复实现 Spring Modulith 已经提供的能力，优先互通
- 不做事件溯源：领域事件用于集成与解耦，不用于重建状态
- 不做低代码或代码生成平台：生成的只是骨架，业务代码由人（或代理）在护栏内编写
- 不为了追热点堆砌 AI 功能：AI 能力必须经过应用服务，受同样的校验、权限与架构规则约束
