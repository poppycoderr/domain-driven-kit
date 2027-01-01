package com.ddk.archguard.starter.rules;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.library.Architectures;

import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * DDD 分层架构的通用 ArchUnit 规则。
 * <p>
 * 这些规则的意义在于：架构约束写在文档里只是建议，写成测试才是约束。
 * 下游项目以 {@code <scope>test</scope>} 引入本 starter，在自己的测试里引用这些常量即可。
 *
 * <pre>{@code
 * class ArchitectureTest {
 *     // DO_NOT_INCLUDE_JARS 不能省：否则 classpath 上包名恰好落进
 *     // ..domain.. 等层匹配的第三方类也会被算进来
 *     private final JavaClasses classes = new ClassFileImporter()
 *             .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
 *             .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
 *             .importPackages("com.example.myapp");
 *
 *     @Test
 *     void layered_architecture_is_respected() {
 *         CommonArchRules.LAYERED_ARCHITECTURE_RULE.check(classes);
 *     }
 *
 *     @Test
 *     void domain_stays_framework_free() {
 *         CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS.check(classes);
 *     }
 * }
 * }</pre>
 *
 * @author Elijah Du
 */
public final class CommonArchRules {

    private CommonArchRules() {
    }

    /**
     * 框架包前缀。领域层不得依赖其中任何一个。Jackson 2 与 Jackson 3（Spring Boot 4 使用的 {@code tools.jackson}）都在内。
     * 需要禁止更多的包时用 {@link #domainMustNotDependOn(String...)}。
     */
    static final String[] FRAMEWORK_PACKAGES = {
            "org.springframework..",
            "com.baomidou..",
            "com.fasterxml.jackson..",
            "tools.jackson..",
            "org.apache.ibatis..",
            "jakarta.persistence..",
            "javax.persistence..",
    };

    /**
     * 分层之外、标了 Spring {@code @Configuration} 的装配类。它要同时看到应用服务和基础设施的实现，所以不受分层规则约束；
     * 分层之外的其他类不享受这个例外。按注解的类名判断，规则本身不依赖 Spring。
     */
    private static final DescribedPredicate<JavaClass> WIRING = JavaClass.Predicates
            .resideOutsideOfPackages("..ui..", "..adapter..", "..application..", "..domain..", "..business..", "..infrastructure..")
            .and(CanBeAnnotated.Predicates.annotatedWith("org.springframework.context.annotation.Configuration"))
            .as("@Configuration classes outside the layers");

    /**
     * 四层依赖方向：UI -> Application -> Domain，Infrastructure 只为实现领域契约而反向依赖 Domain。
     * <p>
     * 任何一层都不能引用 Infrastructure：应用服务依赖领域层的端口（仓储接口、{@code domain.acl} 里的接口），由 Spring 注入实现。
     * 需要同时看到应用服务和实现类的装配代码，写成 {@code @Configuration} 类放在不属于任何一层的包里（例如 {@code config}），不受这条规则约束。
     * <p>
     * 层允许为空：刚生成的骨架、或者没有适配层的纯后台服务，不会因为「某层没有类」而失败。
     */
    public static final ArchRule LAYERED_ARCHITECTURE_RULE = Architectures.layeredArchitecture()
            .consideringAllDependencies()
            .withOptionalLayers(true)
            .layer("UI").definedBy("..ui..", "..adapter..")
            .layer("Application").definedBy("..application..")
            .layer("Domain").definedBy("..domain..")
            .layer("Infrastructure").definedBy("..infrastructure..")

            .whereLayer("UI").mayNotBeAccessedByAnyLayer()
            .whereLayer("Application").mayOnlyBeAccessedByLayers("UI")
            // Infrastructure 可以访问 Domain，因为仓储实现要实现领域层定义的接口
            .whereLayer("Domain").mayOnlyBeAccessedByLayers("Application", "Infrastructure")
            .whereLayer("Infrastructure").mayNotBeAccessedByAnyLayer()
            .ignoreDependency(WIRING, DescribedPredicate.alwaysTrue());

    /**
     * 三层依赖方向：Adapter -> Business，Infrastructure 实现 Business 定义的接口。
     * <p>
     * Business 合并了应用层与领域层，因此不要求它框架无关；约束的重点是依赖倒置——
     * 业务层与适配层都不能直接引用基础设施层的实现类。
     */
    public static final ArchRule THREE_LAYER_ARCHITECTURE_RULE = Architectures.layeredArchitecture()
            .consideringAllDependencies()
            .withOptionalLayers(true)
            .layer("Adapter").definedBy("..adapter..")
            .layer("Business").definedBy("..business..")
            .layer("Infrastructure").definedBy("..infrastructure..")

            .whereLayer("Adapter").mayNotBeAccessedByAnyLayer()
            .whereLayer("Business").mayOnlyBeAccessedByLayers("Adapter", "Infrastructure")
            .whereLayer("Infrastructure").mayNotBeAccessedByAnyLayer()
            .ignoreDependency(WIRING, DescribedPredicate.alwaysTrue());

    /**
     * 领域层必须保持框架无关。
     * <p>
     * 这条规则保护的是<b>可测试性</b>：领域模型一旦依赖 Spring 或 ORM，
     * 就必须起容器才能测，单元测试会退化成集成测试；
     * 同时持久化细节会顺着注解渗进业务模型，让「表结构」反过来决定「业务形状」。
     */
    public static final ArchRule DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(FRAMEWORK_PACKAGES)
            .because("the domain model must be unit-testable without a container, and persistence details must not leak into it")
            .allowEmptyShould(true);

    /**
     * 与 {@link #DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS} 相同，另外禁止项目自己指定的包，例如公司内部的 SDK、旧系统的客户端。
     *
     * @param extraPackages ArchUnit 的包写法，例如 {@code "com.acme.legacy.."}
     */
    public static ArchRule domainMustNotDependOn(String... extraPackages) {
        String[] packages = new String[FRAMEWORK_PACKAGES.length + extraPackages.length];
        System.arraycopy(FRAMEWORK_PACKAGES, 0, packages, 0, FRAMEWORK_PACKAGES.length);
        System.arraycopy(extraPackages, 0, packages, FRAMEWORK_PACKAGES.length, extraPackages.length);
        return noClasses()
                .that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(packages)
                .because("the domain model must be unit-testable without a container, and persistence details must not leak into it")
                .allowEmptyShould(true);
    }

    /**
     * 领域层不得依赖应用层与适配层。
     * <p>
     * {@link #LAYERED_ARCHITECTURE_RULE} 已经覆盖了这一点，
     * 单独提供一条是为了让只想约束领域层纯度的项目可以按需选用。
     */
    public static final ArchRule DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..application..", "..adapter..", "..ui..", "..infrastructure..")
            .because("dependencies must point inwards, and the domain layer is where they end")
            .allowEmptyShould(true);

    /**
     * 应用代码不得依赖 DDK 的 {@code internal} 包。
     * <p>
     * {@code internal} 包里是 starter 的实现细节，可能在任何版本中改名或删除；
     * 依赖它们的代码会在升级 DDK 时无声地坏掉。需要定制时，覆盖对应的 Bean 或实现公开接口。
     */
    public static final ArchRule DDK_INTERNALS_MUST_NOT_BE_USED = noClasses()
            .that().resideOutsideOfPackage("com.ddk..")
            .should().dependOnClassesThat().resideInAPackage("com.ddk..internal..")
            .because("DDK's internal packages are not public API and may change in any release")
            .allowEmptyShould(true);

    /**
     * MCP 工具只能声明在适配层。
     * <p>
     * MCP 工具与 REST 控制器一样是外部协议的入口。放在适配层后，分层规则保证它只能经由应用服务访问领域，
     * 模型因此拿不到仓储，也绕不过应用服务里的事务与业务校验。按注解全限定名匹配，本模块不依赖 Spring AI。
     */
    public static final ArchRule MCP_TOOLS_MUST_RESIDE_IN_ADAPTER = methods()
            .that().areAnnotatedWith("org.springframework.ai.mcp.annotation.McpTool")
            .should().beDeclaredInClassesThat().resideInAPackage("..adapter..")
            .because("an MCP tool is an entry point for an external protocol and may reach the domain only through application services")
            .allowEmptyShould(true);

    /**
     * 定时任务只能声明在适配层。
     * <p>
     * 定时任务和 REST 控制器、MCP 工具一样是用例的入口，只是触发它的是时钟或调度中心。放在适配层后，分层规则保证它只能调用应用服务：
     * 事务、业务校验与领域事件都走同一条路径，不会出现任务里直接改表的旁路。覆盖 Spring 的 {@code @Scheduled} 与 XXL-Job 的
     * {@code @XxlJob}，按注解全限定名匹配，本模块不依赖它们。
     */
    public static final ArchRule SCHEDULED_JOBS_MUST_RESIDE_IN_ADAPTER = methods()
            .that().areAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
            .or().areAnnotatedWith("com.xxl.job.core.handler.annotation.XxlJob")
            .should().beDeclaredInClassesThat().resideInAPackage("..adapter..")
            .because("a scheduled job is an entry point to a use case and may reach the domain only through application services")
            .allowEmptyShould(true);

    /**
     * {@code @Scheduled} 任务必须同时声明 ShedLock 的 {@code @SchedulerLock}。
     * <p>
     * 多实例部署时，没有加锁的任务会在每个实例上各执行一遍，而漏写注解不会有任何报错。这条规则是可选的：
     * 只在使用 {@code ddk-job-starter}（或自行接入 ShedLock）的项目里启用；确实需要每个实例各跑一次的任务（例如刷新本地缓存）
     * 可以用 ArchUnit 的 {@code that()} 条件排除。按注解全限定名匹配，本模块不依赖 ShedLock。
     */
    public static final ArchRule SCHEDULED_JOBS_MUST_BE_LOCKED = methods()
            .that().areAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
            .should().beAnnotatedWith("net.javacrumbs.shedlock.spring.annotation.SchedulerLock")
            .because("without a lock, a scheduled job runs once on every instance")
            .allowEmptyShould(true);

    /**
     * 分层之外的 {@code @Configuration} 类只做装配：非私有方法要么是 {@code @Bean} 方法，要么重写父类或接口的方法
     * （例如 {@code WebMvcConfigurer.addInterceptors}）；也不调用基础设施层里 MyBatis Mapper（类名以 {@code Mapper} 结尾）的方法。
     * <p>
     * 分层规则对这类类整体豁免，是为了让它们能同时看到应用服务和实现类，而不是让它们承载业务逻辑。没有这条规则时，
     * 把代码挪进层外的 {@code @Configuration} 类就能绕开全部分层约束。这条规则是可选的，不改变已有规则：
     * archetype 生成的项目默认启用，已有项目可以自行加上。按注解的类名判断，本模块不依赖 Spring。
     */
    public static final ArchRule WIRING_CLASSES_ONLY_WIRE = CompositeArchRule
            .of(methods()
                    .that().areDeclaredInClassesThat(WIRING)
                    .and().areNotPrivate()
                    .and(DescribedPredicate.not(overridingASupertypeMethod()))
                    .should().beAnnotatedWith("org.springframework.context.annotation.Bean")
                    .allowEmptyShould(true))
            .and(noClasses()
                    .that(WIRING)
                    .should().callMethodWhere(callingAMapper())
                    .allowEmptyShould(true))
            .as("@Configuration classes outside the layers only wire: they declare @Bean methods or override supertype methods, "
                    + "and do not call mappers")
            .because("they are exempt from the layering rules so that they can name implementations, not so that they can hold business logic");

    private static DescribedPredicate<JavaMethod> overridingASupertypeMethod() {
        return DescribedPredicate.describe("override a method of a supertype", method -> {
            String[] parameters = method.getRawParameterTypes().stream().map(JavaClass::getName).toArray(String[]::new);
            JavaClass owner = method.getOwner();
            return Stream.concat(owner.getAllRawSuperclasses().stream(), owner.getAllRawInterfaces().stream())
                    .anyMatch(type -> type.tryGetMethod(method.getName(), parameters).isPresent());
        });
    }

    private static DescribedPredicate<JavaMethodCall> callingAMapper() {
        return DescribedPredicate.describe("calls a method of a mapper in the infrastructure layer", call -> {
            JavaClass target = call.getTargetOwner();
            return target.getSimpleName().endsWith("Mapper") && (target.getPackageName() + ".").contains(".infrastructure.");
        });
    }
}
