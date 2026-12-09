package com.ddk.archguard.starter.rules;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.PackageMatcher;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

/**
 * 模块化单体里限界上下文之间的规则。
 * <p>
 * 上下文之间的代码依赖交给 Spring Modulith 的 {@code ApplicationModules.verify()} 或 ArchUnit 的切片规则；这里的规则补上它们看不到的数据层：
 * 两个工具都只看类之间的依赖，一个上下文映射另一个上下文的表时，它们都不报错。
 *
 * <pre>{@code
 * ArchGuard.check(classes, ContextRules.tablesOwnedByOneContext("com.example.mall.(*).."));
 * }</pre>
 *
 * @author Elijah Du
 */
public final class ContextRules {

    static final String TABLE_NAME = "com.baomidou.mybatisplus.annotation.TableName";

    private static final String OUTSIDE_THE_CONTEXTS = "outside the contexts";

    private ContextRules() {
    }

    /**
     * 每张表只由一个上下文映射：标了 MyBatis-Plus {@code @TableName} 的类按所在上下文分组，同一张表出现在两个及以上的组里就违规，
     * 两边映射它的类各报一条。同一个上下文里多个类映射同一张表（例如写模型和查询模型）不算违规。
     * <p>
     * 上下文由 ArchUnit 的切片写法给出，例如 {@code "com.example.mall.(*).."}，捕获组就是上下文名。不在任何切片里的类算作一组。
     * 表名比较时忽略大小写、反引号、双引号和 schema 前缀，所以 {@code T_ORDER}、{@code `t_order`} 与 {@code mall.t_order} 是同一张表。
     * <p>
     * 只检查 {@code @TableName} 的值：没有写值的 {@code @TableName}、{@code @Select} 等注解里的 SQL、XML Mapper 和 {@code JdbcClient}
     * 都不在检查范围内。保存对方的 ID（例如预占表里的 {@code order_id} 列）不是映射对方的表，不受影响。
     * 这条规则是可选的，只对有多个上下文的项目有意义。按注解全限定名匹配，本模块不依赖 MyBatis-Plus。
     *
     * @param contextPattern ArchUnit 的切片写法，至少有一个捕获组，例如 {@code "com.example.mall.(*).."}
     * @throws IllegalArgumentException 写法里没有捕获组，无法区分上下文
     */
    public static ArchRule tablesOwnedByOneContext(String contextPattern) {
        if (!contextPattern.contains("(")) {
            throw new IllegalArgumentException("The context pattern needs a capture group that names the context, such as "
                    + "\"com.example.mall.(*)..\", but was \"" + contextPattern + "\"");
        }
        PackageMatcher contexts = PackageMatcher.of(contextPattern);
        return classes()
                .that().areAnnotatedWith(TABLE_NAME)
                .should(new OneContextPerTable(contexts))
                .as("Tables mapped with @TableName belong to one context of '" + contextPattern + "'")
                .because("a context that maps another context's table breaks at runtime when that context changes its schema, "
                        + "and no dependency check can see it")
                .allowEmptyShould(true);
    }

    static Optional<String> tableOf(JavaClass type) {
        JavaAnnotation<JavaClass> annotation = type.getAnnotationOfType(TABLE_NAME);
        Object value = annotation.get("value").orElse("");
        String table = value.toString().trim();
        return table.isEmpty() ? Optional.empty() : Optional.of(normalize(table));
    }

    static String normalize(String table) {
        String unquoted = table.replace("`", "").replace("\"", "").trim();
        return unquoted.substring(unquoted.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    private static final class OneContextPerTable extends ArchCondition<JavaClass> {

        private final PackageMatcher contexts;

        private final Map<String, Map<String, List<JavaClass>>> mappingsByTable = new HashMap<>();

        OneContextPerTable(PackageMatcher contexts) {
            super("be the only context that maps their table");
            this.contexts = contexts;
        }

        @Override
        public void init(Collection<JavaClass> mappedClasses) {
            mappingsByTable.clear();
            for (JavaClass type : mappedClasses) {
                tableOf(type).ifPresent(table -> mappingsByTable
                        .computeIfAbsent(table, key -> new TreeMap<>())
                        .computeIfAbsent(contextOf(type), key -> new ArrayList<>())
                        .add(type));
            }
        }

        @Override
        public void check(JavaClass type, ConditionEvents events) {
            Optional<String> table = tableOf(type);
            if (table.isEmpty()) {
                return;
            }
            String context = contextOf(type);
            List<String> others = new ArrayList<>();
            mappingsByTable.getOrDefault(table.get(), Map.of()).forEach((otherContext, mappers) -> {
                if (!otherContext.equals(context)) {
                    mappers.stream()
                            .sorted(Comparator.comparing(JavaClass::getName))
                            .forEach(mapper -> others.add("<" + mapper.getName() + "> in context [" + otherContext + "]"));
                }
            });
            if (!others.isEmpty()) {
                events.add(SimpleConditionEvent.violated(type, "Class <" + type.getName() + "> in context [" + context + "] maps table "
                        + table.get() + ", which is also mapped by " + String.join(", ", others)));
            }
        }

        private String contextOf(JavaClass type) {
            return contexts.match(type.getPackageName())
                    .map(result -> {
                        List<String> groups = new ArrayList<>();
                        for (int i = 1; i <= result.getNumberOfGroups(); i++) {
                            groups.add(result.getGroup(i));
                        }
                        return String.join(".", groups);
                    })
                    .orElse(OUTSIDE_THE_CONTEXTS);
        }
    }
}
