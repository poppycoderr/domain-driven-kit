package com.ddk.archguard.starter.report;

import com.ddk.archguard.starter.rules.CommonArchRules;
import com.ddk.archguard.starter.rules.ContextRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArchGuardTest {

    private static final String VIOLATING_ORDER = "com.ddk.archguard.fixture.four.violation.domain.Order";

    private final JavaClasses violation = new ClassFileImporter().importPackages("com.ddk.archguard.fixture.four.violation");

    private final JavaClasses valid = new ClassFileImporter().importPackages("com.ddk.archguard.fixture.four.valid");

    @Test
    void evaluatesEveryRuleInsteadOfStoppingAtTheFirstFailure() {
        ArchGuardReport report = ArchGuard.evaluate(violation,
                CommonArchRules.LAYERED_ARCHITECTURE_RULE, CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS);

        assertThat(report.violations()).extracting(Violation::ruleId)
                .contains("LAYERED_ARCHITECTURE_RULE", "DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS");
        assertThat(report.violations()).extracting(Violation::className).containsOnly(VIOLATING_ORDER);
        assertThat(report.violations()).allSatisfy(v -> assertThat(v.hint()).contains("domain.acl"));
    }

    @Test
    void failingCheckWritesReportsAndExplainsHowToFix(@TempDir Path dir) throws Exception {
        assertThatThrownBy(() -> ArchGuard.check(violation, dir, CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("[DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS] " + VIOLATING_ORDER)
                .hasMessageContaining("How to fix:")
                .hasMessageContaining(dir.resolve(ArchGuardReport.MARKDOWN_FILE).toString());

        String json = Files.readString(dir.resolve(ArchGuardReport.JSON_FILE));
        assertThat(json).contains("\"violationCount\": 1").contains("\"class\": \"" + VIOLATING_ORDER + "\"");
        assertThat(Files.readString(dir.resolve(ArchGuardReport.MARKDOWN_FILE)))
                .contains("## DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS").contains("**How to fix**");
    }

    @Test
    void passingCheckStillWritesAnEmptyReport(@TempDir Path dir) throws Exception {
        ArchGuardReport report = ArchGuard.check(valid, dir, CommonArchRules.LAYERED_ARCHITECTURE_RULE);

        assertThat(report.hasViolations()).isFalse();
        assertThat(Files.readString(dir.resolve(ArchGuardReport.JSON_FILE))).contains("\"violationCount\": 0");
    }

    @Test
    void aClassOutsideTheLayersIsNotToldToMoveACallOutOfAController(@TempDir Path dir) throws Exception {
        JavaClasses both = new ClassFileImporter().importPackages("com.ddk.archguard.fixture.four.outsider", "com.ddk.archguard.fixture.four.violation");

        ArchGuardReport report = ArchGuard.evaluate(both, CommonArchRules.LAYERED_ARCHITECTURE_RULE);
        report.writeTo(dir);

        String outside = report.violations().stream().filter(v -> v.className().endsWith(".Notifications")).findFirst().orElseThrow().hint();
        String inside = report.violations().stream().filter(v -> v.className().equals(VIOLATING_ORDER)).findFirst().orElseThrow().hint();
        assertThat(outside).isNotEqualTo(inside);
        assertThat(RuleHints.of(CommonArchRules.LAYERED_ARCHITECTURE_RULE, "com.acme.platform.OrderLookup").english())
                .contains("integration events").doesNotContain("controllers");
        assertThat(RuleHints.of(CommonArchRules.THREE_LAYER_ARCHITECTURE_RULE, "com.acme.platform.OrderLookup").chinese()).contains("集成事件");
        assertThat(RuleHints.of(CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_FRAMEWORKS, "com.acme.platform.OrderLookup").english()).contains("PO");
        assertThat(report.violations()).extracting(Violation::ruleId).containsOnly("LAYERED_ARCHITECTURE_RULE");
        assertThat(Files.readString(dir.resolve(ArchGuardReport.MARKDOWN_FILE))).as("both hints, one section")
                .contains(outside).contains(inside).containsOnlyOnce("## LAYERED_ARCHITECTURE_RULE");
    }

    @Test
    void customRulesGetAGenericHint() {
        ArchRule custom = noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("..infrastructure..");

        assertThat(ArchGuard.evaluate(violation, custom).violations())
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.ruleId()).isEqualTo("CUSTOM");
                    assertThat(v.className()).isEqualTo(VIOLATING_ORDER);
                });
    }

    @Test
    void tableOwnershipViolationsNameTheTableTheMappingClassesAndHowToFix(@TempDir Path dir) throws Exception {
        String fixture = "com.ddk.archguard.fixture.tables.shared";
        JavaClasses shared = new ClassFileImporter().importPackages(fixture);
        String previous = System.getProperty(RuleHints.LANGUAGE_PROPERTY);
        try {
            System.setProperty(RuleHints.LANGUAGE_PROPERTY, "en");

            assertThatThrownBy(() -> ArchGuard.check(shared, dir, ContextRules.tablesOwnedByOneContext(fixture + ".(*)..")))
                    .isInstanceOf(AssertionError.class);
        } finally {
            if (previous == null) {
                System.clearProperty(RuleHints.LANGUAGE_PROPERTY);
            } else {
                System.setProperty(RuleHints.LANGUAGE_PROPERTY, previous);
            }
        }

        String markdown = Files.readString(dir.resolve(ArchGuardReport.MARKDOWN_FILE));
        assertThat(markdown)
                .contains("## TABLES_OWNED_BY_ONE_CONTEXT")
                .contains("Only one context may map this table")
                .contains("- `" + fixture + ".inventory.infrastructure.orm.po.OrderStatusPO`: ")
                .contains("- `" + fixture + ".order.infrastructure.orm.po.OrderPO`: ")
                .contains("maps table t_order");
    }

    @Test
    void violationsInConstructorsAreAttributedToTheDeclaringClass() {
        String po = "com.ddk.archguard.fixture.four.violation.infrastructure.OrderPO";

        assertThat(ArchGuard.owningClass(violation, "Constructor <" + VIOLATING_ORDER + ".<init>(" + po + ")> calls method <" + po
                + ".getId()> in (Order.java:10)")).isEqualTo(VIOLATING_ORDER);
        assertThat(ArchGuard.owningClass(violation, "Static Initializer <" + VIOLATING_ORDER + ".<clinit>()> gets field <" + po
                + ".DEFAULT> in (Order.java:5)")).isEqualTo(VIOLATING_ORDER);
    }

    @Test
    void hintsFollowTheConfiguredLanguage() {
        String previous = System.getProperty(RuleHints.LANGUAGE_PROPERTY);
        try {
            System.setProperty(RuleHints.LANGUAGE_PROPERTY, "en");
            assertThat(ArchGuard.evaluate(violation, CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS).violations())
                    .allSatisfy(v -> assertThat(v.hint()).startsWith("The domain layer must not reference types from outer layers"));
            assertThat(ArchGuard.evaluate(violation, noClasses().should().haveSimpleName("Order")).violations())
                    .allSatisfy(v -> assertThat(v.hint()).startsWith("Change the dependencies as the rule describes"));

            System.setProperty(RuleHints.LANGUAGE_PROPERTY, "zh-CN");
            assertThat(ArchGuard.evaluate(violation, CommonArchRules.DOMAIN_MUST_NOT_DEPEND_ON_OUTER_LAYERS).violations())
                    .allSatisfy(v -> assertThat(v.hint()).startsWith("领域层不得引用外层类型"));
        } finally {
            if (previous == null) {
                System.clearProperty(RuleHints.LANGUAGE_PROPERTY);
            } else {
                System.setProperty(RuleHints.LANGUAGE_PROPERTY, previous);
            }
        }
    }

    @Test
    void jsonEscapesQuotesAndLineBreaks() {
        Violation v = new Violation("CUSTOM", "rule \"x\"", null, "line1\nline2\\", "hint");

        assertThat(new ArchGuardReport(List.of(v)).toJson())
                .contains("\"class\": null")
                .contains("\"detail\": \"line1\\nline2\\\\\"")
                .contains("\"ruleDescription\": \"rule \\\"x\\\"\"");
    }
}
