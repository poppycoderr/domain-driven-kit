# DDK ArchGuard Starter

Executable architecture rules for DDD projects, built on ArchUnit. Layering written in a document is a suggestion; written as a test it fails the build.

## In 30 seconds

1. Add the dependency with `test` scope; the version comes from the `ddk-dependencies` BOM:

   ```xml
   <dependency>
       <groupId>com.domaindrivenkit</groupId>
       <artifactId>ddk-archguard-starter</artifactId>
       <scope>test</scope>
   </dependency>
   ```

2. Write the `ArchitectureTest` shown under [Usage](#usage), importing your application's root package.
3. Check it: reference a `*Mapper` from a controller and run `mvn test`. The test fails with a report that names the class, the rule and how to fix it.

## Usage

```xml
<dependency>
    <groupId>com.domaindrivenkit</groupId>
    <artifactId>ddk-archguard-starter</artifactId>
    <scope>test</scope>
</dependency>
```

Always use `test` scope: the rules expose ArchUnit types, so ArchUnit is a compile dependency of this module.

```java
class ArchitectureTest {

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.app");

    @Test
    void architectureIsRespected() {
        ArchGuard.check(classes,
                CommonArchRules.LAYERED_ARCHITECTURE_RULE,
                CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS,
                CommonArchRules.DDK_INTERNALS_MUST_NOT_BE_USED);
    }
}
```

Each rule can still be checked on its own with `rule.check(classes)`.

- `DO_NOT_INCLUDE_JARS` keeps library classes whose packages happen to match a layer, such as `com.ddk.core.domain`, out of the analysis.
- `DO_NOT_INCLUDE_TESTS` skips test classes, which often reach across layers to set up scenarios.

## Violation reports

`ArchGuard.check` evaluates every rule instead of stopping at the first failure, then writes a report to `target/archguard/` (override with `-Dddk.archguard.report-dir=...`):

| File | For |
|---|---|
| `violations.md` | People and AI coding agents: violations grouped by rule, each with a concrete fix |
| `violations.json` | Tools and agents that parse the result: `rule`, `class`, `detail`, `hint`, `ruleDescription` per violation |

The assertion message carries the same content, so a failing build log is enough to act on:

```text
Architecture violated: 2 violation(s). Fix the code; do not delete or relax the rules.
Report: target/archguard/violations.md

[LAYERED_ARCHITECTURE_RULE] com.acme.order.domain.model.Order
  Field <com.acme.order.domain.model.Order.state> has type <com.acme.order.infrastructure.orm.po.OrderPO> in (Order.java:0)
  How to fix: Dependencies point adapter → application → domain, and infrastructure only implements the interfaces in domain.acl. ...

[DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS] com.acme.order.domain.model.Order
  Field <com.acme.order.domain.model.Order.state> has type <com.acme.order.infrastructure.orm.po.OrderPO> in (Order.java:0)
  How to fix: The domain layer must not reference types from outer layers: define a port in domain.acl for the capability and implement it in infrastructure, and pass the data in as parameters or value objects.
```

Rules outside `CommonArchRules` are reported with the rule ID `CUSTOM` and a generic hint.

Hints come in English and Chinese. The language follows the JVM's default locale: Chinese on a Chinese locale, English otherwise. To force one, set the system property `ddk.archguard.language` to `en` or `zh`, for example `mvn verify -DargLine="-Dddk.archguard.language=zh"`.

## Rules

Both layering rules make one exception: a class annotated with Spring's `@Configuration` that sits outside the layers (for example in a `config` package) may reference any layer, because wiring sometimes has to name an implementation. Other classes outside the layers get no exception.

| Rule | Checks |
|---|---|
| `LAYERED_ARCHITECTURE_RULE` | Four layers: `..adapter..`/`..ui..` → `..application..` → `..domain..`; `..infrastructure..` only implements domain ports and is referenced by no other layer, application services included |
| `THREE_LAYER_ARCHITECTURE_RULE` | Three layers: `..adapter..` → `..business..`; `..infrastructure..` implements business interfaces and is referenced by no other layer |
| `DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS` | `..domain..` does not use Spring, MyBatis(-Plus), Jackson 2 or 3, or JPA. `CommonArchRules.domainMustNotDependOn("com.acme.legacy..")` adds packages of your own |
| `DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS` | `..domain..` does not depend on application, adapter or infrastructure packages |
| `DDK_INTERNALS_MUST_NOT_BE_USED` | Application code does not depend on `com.ddk..internal..`, which holds starter implementation details that may change in any release |
| `SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER` | `@Scheduled` and `@XxlJob` methods are declared in `..adapter..` classes, so a job is one more entry point that goes through application services |
| `WIRING_CLASSES_ONLY_WIRE` | Optional, on in generated projects: a `@Configuration` class outside the layers, which the layering rules exempt so that it can name implementations, only wires. Its non-private methods are `@Bean` methods or override a supertype method (such as `WebMvcConfigurer.addInterceptors`), and it calls no method of a `*Mapper` in `..infrastructure..` |
| `SCHEDULED_JOBS_MUST_BE_LOCKED` | Optional, for projects using ShedLock: every `@Scheduled` method also carries `@SchedulerLock`, so no job silently runs on every instance |
| `MCP_TOOLS_MUST_RESIDE_IN_ADAPTER` | `@McpTool` methods are declared in `..adapter..` classes, so tools reach the domain only through application services |

```text
four layers                               three layers
  adapter ──► application ──► domain        adapter ──► business
                   │            ▲                          ▲
                   └──► infrastructure                infrastructure
```

Every rule passes on projects where a layer has no classes yet, so a freshly generated skeleton builds without placeholder code.

## Between contexts in a modular monolith

`ContextRules.tablesOwnedByOneContext(pattern)` is optional and only matters with more than one bounded context in one codebase, such as `ddk-mall`. It groups the classes annotated with MyBatis-Plus `@TableName` by context and fails when two contexts map the same table: that context breaks at runtime when the owner changes its schema, and no check on code dependencies can see it.

```java
ArchGuard.check(classes, ContextRules.tablesOwnedByOneContext("com.example.mall.(*).."));
```

- The pattern is ArchUnit's slice notation; its capture group names the context. Classes outside every slice count as one group, so shared technical code that alone maps a table passes.
- Table names are compared without case, backquotes, double quotes or a schema prefix: `T_ORDER`, `` `t_order` `` and `mall.t_order` are one table. Several classes of one context may map the same table, such as a write model and a query model.
- Keeping another context's ID, such as an `order_id` column, is not mapping its table. A context that needs another one's data subscribes to its integration events and keeps a table of its own.
- Only `@TableName` values are checked. SQL in `@Select` and the like, XML mappers, `JdbcClient` and an `@TableName` without a value are not.
- Code dependencies between contexts are not this rule's job: Spring Modulith's `ApplicationModules.of(...).verify()` catches references to another context's internals, including a detour through a shared `@Configuration` class that the layering rules exempt. `ddk-mall` runs both.

The report names the rule `TABLES_OWNED_BY_ONE_CONTEXT` and lists each mapping class with the classes of the other contexts that map the same table.

## Custom package names

Layers are matched by package name. If your packages differ, copy the rule from `CommonArchRules` and change its `definedBy(...)` patterns.

## Common errors

| Symptom | Cause | Fix |
|---|---|---|
| `Rule '...' failed to check any classes` | The imported package matches no class, often a typo in `importPackages(...)` | Import your application's root package |
| Violations in classes of a library, such as `com.ddk.core.domain` | Jars were imported along with your code | Add `ImportOption.Predefined.DO_NOT_INCLUDE_JARS` |
| Violations in test classes | Tests were imported; they often reach across layers to set up a scenario | Add `ImportOption.Predefined.DO_NOT_INCLUDE_TESTS` |
| `DDK_INTERNALS_MUST_NOT_BE_USED` fails | Your code uses a class from a `com.ddk.*.internal` package, which can change in any release | Use the public type the starter documents, or declare your own bean |
| A wiring class that has to name implementation classes breaks the layering rule | Wiring belongs outside the layers | Put it in a `@Configuration` class in a package outside the layers, such as `config`, and keep business logic out of it |
| `WIRING_CLASSES_ONLY_WIRE` fails | A `@Configuration` class outside the layers holds a business method or queries a mapper while wiring | Move the method into an application service and the query into an infrastructure implementation; a `@Bean` method only creates objects |
| `TABLES_OWNED_BY_ONE_CONTEXT` fails | A context maps a table that another context also maps, often to read the other context's data directly | Keep the mapping in the context that writes the table. The other context subscribes to its integration events and keeps a table of its own, or calls a query it exposes |
