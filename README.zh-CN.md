<p align="center">
    <img src="./assets/brand/logo.svg" alt="Domain Driven Kit" width="140" />
</p>

<h1 align="center">Domain Driven Kit</h1>

<p align="center">
    <b>让 Spring Boot 项目里的 DDD 可执行。</b><br/>领域模型开箱即用，架构规则跑在 CI 里，人和 AI 编码代理共用同一套护栏。
</p>

<p align="center">
    <a href="https://github.com/poppycoderr/domain-driven-kit/actions/workflows/build.yml"><img src="https://github.com/poppycoderr/domain-driven-kit/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
    <a href="https://github.com/poppycoderr/domain-driven-kit/releases/latest"><img src="https://img.shields.io/github/v/release/poppycoderr/domain-driven-kit?color=6366F1" alt="Latest release" /></a>
    <a href="./LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="License" /></a>
    <img src="https://img.shields.io/badge/Java-21%20%7C%2025-ED8B00?logo=openjdk&logoColor=white" alt="Java 21 | 25" />
    <img src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot 4.2" />
    <a href="https://domaindrivenkit.com/ddk/"><img src="https://img.shields.io/badge/docs-codesphere-06B6D4" alt="Docs" /></a>
</p>

<p align="center">
    <a href="./README.md">English</a> · <b>简体中文</b> · <a href="https://domaindrivenkit.com/ddk/">文档站</a> · <a href="./ROADMAP.zh-CN.md">开发计划</a>
</p>

---

<p align="center">
    <img src="./assets/demo/guardrail.svg" alt="生成项目、破坏分层、mvn verify 失败并给出修复建议、修复后构建通过" width="900" />
</p>

<p align="center">
    <sub>生成项目，让领域模型引用持久化对象，构建随即失败，并指出是哪条规则、哪个类、怎么改。输出取自一次真实运行。</sub>
</p>

## 亮点

- 🧱 **领域模型基类**：`Identifier`、`ValueObject`、`Entity`、`AggregateRoot`、领域事件与规约，零框架依赖并由测试保证
- 🛡️ **让构建失败的架构规则**：三层 / 四层 ArchUnit 规则，每个生成的项目都自带
- 🗄️ **安全的持久化**：带乐观锁的 MyBatis-Plus 通用仓储，映射器缺失或重复在启动期就报错
- ⚡ **两级缓存**：Caffeine + Redis，跨实例失效广播、Redis 故障降级、反序列化白名单
- 🤖 **为 AI 编码代理准备好**：生成的项目自带 `AGENTS.md`、`CLAUDE.md` 与 Claude Code Skills；架构测试失败时输出代理能照着改的报告；用例可以暴露为 MCP 工具
- 🧩 **12 个 Spring Boot starter**，统一 `ddk.*` 配置：Web、MyBatis、Redis、缓存、多数据源、链路追踪、领域事件、MCP、并发控制、定时任务、读模型投影、ArchGuard
- 🚀 **几分钟上手**：Maven archetype 与可运行示例，CI 在 Java 21 与 25 上构建测试

## 项目定位

`domain-driven-kit` 不是一个“大而全”的业务框架，而是一个持续演进的 **Java DDD 工程化工具箱**。它把分层架构、通用响应、异常体系、分页、对象映射、仓储抽象、Spring Boot starter 和架构守卫沉淀成可复用代码，帮助团队把 DDD 从概念落到项目结构和代码约束上。

<p align="center">
    <img src="./assets/diagrams/ddk-system-overview.svg" alt="DDK system overview" />
</p>

适合这些场景：

- 新项目想快速建立清晰的 DDD / 分层架构骨架
- 团队需要统一 Controller、Application、Domain、Infrastructure 的职责边界
- 希望把异常、响应、分页、仓储、对象映射这类重复代码标准化
- 希望用 ArchUnit 把架构规则放进测试和 CI，而不是只写在文档里

### 与 COLA、Spring Modulith、jMolecules 的关系

这几个项目和 DDK 有重叠，但要解决的问题不同。它们并不互斥，DDK 还直接构建在其中一个之上。

| 项目 | 提供什么 | 适合的情况 |
|---|---|---|
| [COLA](https://github.com/alibaba/COLA) | 一套分层应用架构与 archetype，加上扩展点、状态机等组件 | 想采用阿里的 COLA 分层和它的组件 |
| [Spring Modulith](https://spring.io/projects/spring-modulith) | 校验业务模块之间的边界、模块级集成测试、事件发布记录 | 主要关心模块化单体里各模块互不越界 |
| [jMolecules](https://github.com/xmolecules/jmolecules) | 用注解和接口在代码里标出 DDD 与架构概念，并由集成工具据此生成规则和样板代码 | 只想表达概念，实现方式完全自己决定 |
| DDK | 构建块的基类、基于 MyBatis-Plus 的仓储、常用中间件的 starter、archetype、带修复建议的架构规则、面向 AI 编码代理的约定 | 想在 Spring Boot 4 和 MyBatis-Plus 上尽快得到一个可运行的 DDD 项目，并且从第一天起就有规则约束 |

DDK 不是 Spring Modulith 的替代品：DDK 的可靠领域事件直接使用 Modulith 的事件发布记录，DDK 项目内部的模块边界也仍然可以用它来校验。DDK 的分层规则和 Modulith 的模块规则检查的是同一份代码的两个不同维度。

jMolecules 和 DDK 不冲突，但 DDK 也没有为它做适配。`ddk-core` 只依赖 JDK 和 JSpecify，所以 DDK 的基类没有实现 jMolecules 的接口。两者仍然可以在同一个项目里并用：在继承 DDK 基类的类上加 jMolecules 的注解，例如 `@AggregateRoot`、`@ValueObject`，再叠加 jMolecules 的集成。两边描述同一个概念时，DDK 的仓储和架构规则看的是 DDK 的基类。让基类同时实现 jMolecules 的接口可以放在 1.x 的次版本里做，因为增加接口是兼容的变化。

## 快速开始

DDK 从 0.10.0 起发布在 Maven 中央仓库，groupId 是 `com.domaindrivenkit`。环境要求：JDK 21+、Maven 3.9+、Spring Boot 4.2.x。

**1.3.0** 已发布：DDK 基于 Spring Boot 4.2、Spring AI 2.1 和 Spring Modulith 2.2 构建。从 1.2.x 升级时，把 Spring Boot 父 pom 和 DDK 版本一起改，不需要迁移。1.0 起破坏性变更只出现在主版本，见 [COMPATIBILITY.zh-CN.md](./COMPATIBILITY.zh-CN.md)。每一步升级（包括从 0.12）见[升级指南](https://domaindrivenkit.com/ddk/upgrade)。

生成一个四层架构服务（三层用 `ddk-layer3-archetype`）：

```bash
mvn archetype:generate \
  -DarchetypeGroupId=com.domaindrivenkit \
  -DarchetypeArtifactId=ddk-layer4-archetype \
  -DarchetypeVersion=1.3.0 \
  -DgroupId=com.acme \
  -DartifactId=order-service \
  -Dpackage=com.acme.order \
  -DinteractiveMode=false
cd order-service && mvn verify
```

已有的 Spring Boot 4.2 项目引入 BOM，之后的依赖不用写版本。BOM 管理所有 DDK 模块，以及 DDK 锁定版本的几个库（Spring Modulith、RocketMQ 客户端、springdoc、Okio）；Spring Boot 本身仍由项目的 Spring Boot 父 pom 或 BOM 管理。

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.domaindrivenkit</groupId>
            <artifactId>ddk-dependencies</artifactId>
            <version>1.3.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>com.domaindrivenkit</groupId>
        <artifactId>ddk-web-starter</artifactId>
    </dependency>
    <dependency>
        <groupId>com.domaindrivenkit</groupId>
        <artifactId>ddk-mybatis-starter</artifactId>
    </dependency>

    <!-- 架构规则只放在测试类路径上 -->
    <dependency>
        <groupId>com.domaindrivenkit</groupId>
        <artifactId>ddk-archguard-starter</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

完整说明见：[快速开始](https://domaindrivenkit.com/ddk/quickstart)。

### 校验构件

Maven 中央仓库上的构件用 DDK 的发布密钥签名，指纹 `02F5 D443 996C 2388 C803 9D6C AE07 FF4C 8842 56F0`（[公钥](https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x02F5D443996C2388C8039D6CAE07FF4C884256F0)）。从中央仓库下载 jar 和对应的 `.asc`，导入公钥后验签；`gpg` 应当报告签名有效，并显示这个主密钥指纹：

```bash
curl -fsSO https://repo.maven.apache.org/maven2/com/domaindrivenkit/ddk-core/1.3.0/ddk-core-1.3.0.jar
curl -fsSO https://repo.maven.apache.org/maven2/com/domaindrivenkit/ddk-core/1.3.0/ddk-core-1.3.0.jar.asc
gpg --keyserver hkps://keyserver.ubuntu.com --recv-keys 02F5D443996C2388C8039D6CAE07FF4C884256F0
gpg --verify ddk-core-1.3.0.jar.asc ddk-core-1.3.0.jar
```

[GitHub Release](https://github.com/poppycoderr/domain-driven-kit/releases) 上的 jar 由发布工作流构建，附有构建来源证明：`gh attestation verify <jar> --repo poppycoderr/domain-driven-kit`。两处的构件是同一个 tag 的两次构建。从 1.1.0 起构建可复现，发布时会核对两处的文件是否相同，所以中央仓库的 jar 和 GitHub Release 的 jar SHA-256 相同，来源证明和签名对两处都有效。1.0.x 及更早版本的 jar 互不相同：jar 和 `.asc` 要取自同一处。

### 快照与旧版本

开发中的快照和 0.10.0 之前的版本（groupId `com.ddk`）不在中央仓库。`scripts/ddk.sh` 从源码构建它们，装进本地 Maven 仓库，再用 archetype 生成项目；0.10.0 起的发布版本则直接从中央仓库下载。从源码构建需要 JDK 21.0.8 或更新的版本，脚本会检查；应用本身只需要 Java 21：

```bash
curl -fsSL https://raw.githubusercontent.com/poppycoderr/domain-driven-kit/main/scripts/ddk.sh | DDK_REF=main bash -s -- new order-service --group com.acme
```

不设 `DDK_REF` 时使用最新的发布版本；`DDK_REF=v0.9.0` 指定某个发布版本，`--layers 3` 生成三层骨架，`ddk.sh help` 查看全部选项。之后再运行时，只有 ref 相同、提交相同、Maven 产物仍在，才会复用已有的安装。想手动构建，在本仓库的克隆里执行 `mvn -B install`。

## 模块

DDK 由个人维护，目前处于 0.x 阶段：次版本可能包含破坏性变更，每一项都记录在 [CHANGELOG](./CHANGELOG.md) 里，需要做的事见[升级指南](https://domaindrivenkit.com/ddk/upgrade)。0.10.0 起的版本同时发布到 Maven 中央仓库和 GitHub Release，校验方法见[校验构件](#校验构件)。版本之间保持哪些兼容、1.0 冻结哪些内容，见 [COMPATIBILITY.zh-CN.md](./COMPATIBILITY.zh-CN.md)；哪些版本会得到修复、在什么环境下测试过、怎么回退，见 [SUPPORT.zh-CN.md](./SUPPORT.zh-CN.md)。

| 模块 | 当前能力 | 状态 |
|---|---|---|
| `ddk-core` | 领域模型基类、`ApiResponse`、异常体系、分页对象、Mapper 注册表、仓储契约 | 可用 |
| `ddk-test` | 聚合与业务规则断言，Redis、MySQL、RocketMQ 的 Testcontainers 预置 | 可用，DDK 自己的测试在用 |
| `ddk-mybatis` | MyBatis-Plus 通用仓储、查询条件解析、分页适配、乐观锁、领域事件发布 | 可用，含 H2 集成测试 |
| `ddk-web-starter` | Jackson、CORS、全局异常处理，引入 springdoc 时把错误约定写进接口文档，`ddk.web.*` 可配 | 可用 |
| `ddk-mybatis-starter` | 分页、乐观锁、防全表更新删除、雪花 ID，由操作者上下文驱动的审计字段与多租户，`ddk.mybatis.*` 可配 | 可用，含 H2 集成测试 |
| `ddk-event-starter` | 领域事件的 Spring 发布实现 | 可用 |
| `ddk-mcp-starter` | 把应用用例暴露为 MCP 工具：参数校验、错误码、审计日志，默认 streamable HTTP | 可用，含 MCP 客户端端到端测试 |
| `ddk-concurrency-starter` | 基于 Redisson 的 `@AggregateLock`、`@Idempotent`、`@RateLimit`：同一聚合同时只有一个操作，同一请求只执行一次，按用户或租户限流 | 可用，含 Redis 集成测试 |
| `ddk-job-starter` | 基于 ShedLock 的定时任务：多实例下同一时刻只在一个实例上执行，锁放在 Redis | 可用，含 Redis 集成测试 |
| `ddk-projection-starter` | 从写模型刷新的读模型：事务里标记、提交后刷新、失败重试、可重建 | 可用，在 H2、MySQL、PostgreSQL 上测试 |
| `ddk-redis-starter` | 带类型白名单的 JSON `RedisTemplate` | 可用 |
| `ddk-cache-starter` | Caffeine（L1）+ Redis（L2）两级缓存，跨实例失效广播，Redis 故障降级 | 可用，含 Redis 集成测试 |
| `ddk-archguard-starter` | DDD 分层与领域层纯度的 ArchUnit 规则 | 可用 |
| `ddk-dependencies` | BOM，下游 import 后无需再写版本号 | 可用 |
| `ddk-db-starter` | 按名字注册多数据源，连接池参数可配，主数据源启动期校验 | 可用，在 PostgreSQL 和 MySQL 上测试 |
| `ddk-tracer-starter` | 链路追踪，traceId 写入响应头 | 可用 |
| `ddk-archetypes` | 三层 / 四层 Maven archetype，生成即带架构守卫测试 | 可用，含生成项目的集成测试 |
| `ddk-examples` | `ddk-example-user`：可运行的四层用户注册示例。[`ddk-mall`](./ddk-examples/ddk-mall)：订单、库存、支付三个上下文通过集成事件协作的参考应用，把各个 starter 放在一起用 | 可用 |

## 领域模型

<p align="center">
    <img src="./assets/diagrams/ddk-domain-model.svg" alt="DDK domain model base classes" />
</p>

`com.ddk.core.domain` 只做三件事：

- **给身份一个类型**：`Identifier` 让 `UserId(1)` 不等于 `OrderId(1)`，参数传反在编译期就报错
- **区分按值相等与按身份相等**：`ValueObject`（空接口，`record` 可直接实现）与 `Entity`
- **给领域事件一个收集与发布的位置**：`AggregateRoot` 登记事件，`DomainEventPublisher` 在事务提交后发布

这个包不依赖 Spring、MyBatis、Jackson 或任何框架，这条约束由 `DomainPackagePurityTest` 强制执行，不是写在文档里的君子协定。

基类只提供机制，不强制流程，也不要求整套接受——只想用 `ValueObject` 就只用它。

## 架构守卫

<p align="center">
    <img src="./assets/diagrams/ddk-layer-flow.svg" alt="DDK four-layer request flow" />
</p>

核心约束：

- `adapter` 只做协议适配，不写业务规则
- `application` 负责编排用例、事务和领域对象调用
- `domain` 保存业务规则，不依赖 Spring、MyBatis、Jackson 等框架
- `infrastructure` 实现领域层定义的仓储和外部依赖接口

这些约束写在文档里只是建议，写成测试才是约束：

```java
class ArchitectureTest {

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.myapp");

    @Test
    void layered_architecture_is_respected() {
        CommonArchRules.LAYERED_ARCHITECTURE_RULE.check(classes);
    }

    @Test
    void domain_stays_framework_free() {
        CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS.check(classes);
    }
}
```

违反时构建直接失败。完整示例见 [`ddk-examples/ddk-example-user`](./ddk-examples/ddk-example-user)。

## 模块结构

<p align="center">
    <img src="./assets/diagrams/ddk-module-map.svg" alt="DDK module map" />
</p>

```text
domain-driven-kit
├── ddk-dependencies      BOM，下游 import 后无需再写各模块版本号
├── ddk-core              核心抽象：领域模型、异常、响应、分页、映射、仓储契约
├── ddk-test              领域断言与 Testcontainers 预置
├── ddk-mybatis           MyBatis-Plus 仓储实现与查询适配
├── ddk-starters          Spring Boot starter 集合
│   ├── ddk-web-starter
│   ├── ddk-mybatis-starter
│   ├── ddk-redis-starter
│   ├── ddk-cache-starter
│   ├── ddk-db-starter
│   ├── ddk-tracer-starter
│   ├── ddk-event-starter
│   ├── ddk-mcp-starter
│   ├── ddk-concurrency-starter
│   ├── ddk-job-starter
│   ├── ddk-projection-starter
│   └── ddk-archguard-starter
├── ddk-archetypes        三层 / 四层项目骨架
└── ddk-examples          示例工程
```

`ddk-core` 的包结构：

```text
com.ddk.core
├── domain        领域模型基类，零框架依赖
├── repository    GenericRepository 契约
├── page          PageQuery / PageResponse / Sort
├── mapper        MapperProvider 与 @EnhancedMapper
├── response      ApiResponse
└── exception     ErrorCode 与异常体系
```

## 开发计划

<p align="center">
    <img src="./assets/diagrams/ddk-roadmap.svg" alt="DDK roadmap" />
</p>

已经发布：

1. **v0.1 现代基线**：Spring Boot 4.1 / Jackson 3，首个 GitHub Release
2. **v0.2 AI 协作**：生成项目自带 `AGENTS.md` 与 Skills，ArchGuard 输出代理可读的违规报告，基于 Spring AI 的 MCP starter
3. **v0.3 可靠领域事件**：事务性 Outbox、Kafka / RocketMQ 投递、事件契约、幂等消费
4. **v0.4 中间件集成**：聚合锁、防重复提交与限流、定时任务、Flyway、接口文档里的错误约定、`ddk-test`

5. **v0.5 操作者上下文**：由同一个操作者上下文驱动的审计字段与多租户（取不到租户即拒绝执行），ArchGuard 英文修复建议
6. **v0.6 事件的两端**：声明式消费、跨上下文随事件传递的链路、参考应用 `ddk-mall`
7. **v0.7 在出错的地方报错**：事务之外发布的事件、事务里面加的锁当场拒绝；定时任务的锁不再依赖 Redis
8. **v0.8 查询侧**：从写模型刷新、可重建的读模型，行级数据权限

9. **v0.9 可靠性与生产路径**：投影收敛、安全的防重复提交、稳定的消费方身份、后台工作的租户、事件与投影的运维、[升级指南](https://domaindrivenkit.com/ddk/upgrade)
10. **v0.10 可采用与可升级**：groupId 改为 `com.domaindrivenkit`、公开 API 与依赖审查、发布产物的构建来源证明、Maven 中央仓库的签名准备、升级演练
11. **v0.11 冻结前的契约**：写明数据与传输格式和平台政策、已发布数据的 fixture、带断言的升级与回退演练、1.0 冻结清单草案
12. **v0.12 冻结前的决定**：被取消的请求返回 503、DB starter 转为稳定而 Seata starter 弃用、事件指标后台采样、更多模块的原生镜像、每个 starter 的 30 秒上手

13. **v1.0 冻结**：只冻结经过验证的部分，配一张支持矩阵，此后严格遵守语义化版本；2026-11-13 发布

14. **v1.1 失败之后与租户贯通**：失败消息的出口、带租户的 key、看板和告警规则、tracer starter 转正、可复现构建；2026-12-04 发布

15. **v1.2 上下文之间的护栏**：每张表只由一个限界上下文映射的规则，以及一个评测任务，它让 1.2 放弃了「一个事务只改一个聚合」的规则；2026-12-09 发布
16. **v1.3 Spring Boot 4.2**：基于 Spring Boot 4.2、Spring AI 2.1 和 Spring Modulith 2.2 构建，事件发布的重投上限仍用 DDK 自己的实现；2026-12-20 发布（[最新版本](./ROADMAP.zh-CN.md#最新版本13)）

接下来：还没有规划下一个版本。有了具体需要，才把[候选池](./ROADMAP.zh-CN.md#候选池)里的一项放进来。

完整路线图见 [ROADMAP.zh-CN.md](./ROADMAP.zh-CN.md)。

## 文档

- [DDK 文档首页](https://domaindrivenkit.com/ddk/)
- [快速开始](https://domaindrivenkit.com/ddk/quickstart)
- [领域模型基类](https://domaindrivenkit.com/ddk/core/domain-model)
- [分层约定与架构守卫](https://domaindrivenkit.com/ddk/conventions)
- [升级指南](https://domaindrivenkit.com/ddk/upgrade)
- [开发与重构计划](https://domaindrivenkit.com/ddk/contributing)

## 贡献

欢迎提交 issue 或 PR，做法见 [CONTRIBUTING.md](./CONTRIBUTING.md)。第一次贡献可以从标着 [`good first issue`](https://github.com/poppycoderr/domain-driven-kit/labels/good%20first%20issue) 的 issue 开始。每个 starter 的 README 开头是 **In 30 seconds**（30 秒上手），结尾是 **Common errors**（常见错误），starter 表现不符合预期时先看那里。

当前项目仍在持续完善中，优先接受这几类贡献：

- 修复 starter 装配和配置问题
- 补测试和最小可运行示例
- 改进 DDD 分层示例和文档
- 对已有设计提出更清晰的工程取舍

提交前请运行 `mvn verify`：它会检查格式（Spotless，可用 `mvn spotless:apply` 自动修复）并要求每个模块行覆盖率不低于 70%、分支覆盖率不低于 50%。主代码处于 `@NullMarked` 之下，可能为 `null` 的位置要标 `@Nullable`，否则 NullAway 会让编译失败。

## 开发工具

<p>
    <a href="https://www.jetbrains.com/idea/"><img src="https://img.shields.io/badge/IntelliJ%20IDEA-000000?logo=intellijidea&logoColor=white" alt="IntelliJ IDEA" /></a>
    <a href="https://claude.com/claude-code"><img src="https://img.shields.io/badge/Claude%20Code-D97757?logo=claude&logoColor=white" alt="Claude Code" /></a>
    <a href="https://openai.com/codex"><img src="https://img.shields.io/badge/Codex-111111" alt="Codex" /></a>
    <a href="https://github.com/features/actions"><img src="https://img.shields.io/badge/GitHub%20Actions-2088FF?logo=githubactions&logoColor=white" alt="GitHub Actions" /></a>
    <a href="https://vitepress.dev"><img src="https://img.shields.io/badge/VitePress-646CFF?logo=vitepress&logoColor=white" alt="VitePress" /></a>
    <a href="https://docsify.js.org"><img src="https://img.shields.io/badge/docsify-42B983?logo=docsify&logoColor=white" alt="docsify" /></a>
</p>

- 代码与文档在 IntelliJ IDEA 中借助 Claude Code 和 Codex 编写，所有改动都经过人工审阅、测试与 CI 校验后合并。
- 文档站 [codesphere](https://domaindrivenkit.com) 基于 VitePress 构建，早期版本使用 docsify。

## 许可证

[Apache License 2.0](./LICENSE)。可以自由使用、修改和分发，包括商业用途；分发时保留版权与许可声明，修改过的文件需注明改动。
