package com.ddk.archguard.starter.rules;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContextRulesTest {

    private static final String FIXTURE = "com.ddk.archguard.fixture.tables.";

    private static JavaClasses fixture(String name) {
        return new ClassFileImporter().importPackages(FIXTURE + name);
    }

    private static ArchRule rule(String fixture) {
        return ContextRules.tablesOwnedByOneContext(FIXTURE + fixture + ".(*)..");
    }

    private static List<String> violations(ArchRule rule, String fixture) {
        EvaluationResult result = rule.evaluate(fixture(fixture));
        return result.getFailureReport().getDetails();
    }

    @Test
    void rejectsATableThatTwoContextsMap() {
        List<String> details = violations(rule("shared"), "shared");

        assertThat(details).hasSize(2);
        assertThat(details).anySatisfy(detail -> assertThat(detail)
                .contains("<" + FIXTURE + "shared.inventory.infrastructure.orm.po.OrderStatusPO> in context [inventory] maps table t_order")
                .contains("<" + FIXTURE + "shared.order.infrastructure.orm.po.OrderPO> in context [order]"));
        assertThat(details).anySatisfy(detail -> assertThat(detail)
                .contains("<" + FIXTURE + "shared.order.infrastructure.orm.po.OrderPO> in context [order] maps table t_order"));
    }

    @Test
    void failsTheBuildThroughCheck() {
        assertThatThrownBy(() -> rule("shared").check(fixture("shared")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Tables mapped with @TableName belong to one context")
                .hasMessageContaining("OrderStatusPO");
    }

    @Test
    void comparesTableNamesWithoutCaseQuotesOrSchema() {
        List<String> details = violations(rule("spelled"), "spelled");

        assertThat(details).hasSize(4);
        assertThat(details).allSatisfy(detail -> assertThat(detail).contains("maps table t_order"));
        assertThat(String.join("\n", details))
                .contains("UpperCaseOrderPO> in context [inventory]", "QuotedOrderPO> in context [payment]", "SchemaOrderPO> in context [report]");
    }

    @Test
    void acceptsContextsThatMapTheirOwnTablesAndKeepOtherContextsIds() {
        assertThatCode(() -> rule("separate").check(fixture("separate"))).doesNotThrowAnyException();
    }

    @Test
    void acceptsTablesMappedOnlyOutsideTheContexts() {
        ArchRule contexts = ContextRules.tablesOwnedByOneContext(FIXTURE + "platform.(order|inventory)..");

        assertThatCode(() -> contexts.check(fixture("platform"))).doesNotThrowAnyException();
    }

    @Test
    void treatsClassesOutsideTheContextsAsAGroupOfTheirOwn() {
        ArchRule onlyOrder = ContextRules.tablesOwnedByOneContext(FIXTURE + "shared.(order)..");

        assertThat(violations(onlyOrder, "shared"))
                .anySatisfy(detail -> assertThat(detail).contains("OrderStatusPO> in context [outside the contexts] maps table t_order"));
    }

    @Test
    void passesOnProjectsWithoutMappedClasses() {
        assertThatCode(() -> ContextRules.tablesOwnedByOneContext("com.ddk.archguard.fixture.four.(*)..")
                .check(new ClassFileImporter().importPackages("com.ddk.archguard.fixture.four.valid")))
                .doesNotThrowAnyException();
    }

    @Test
    void requiresACaptureGroupThatNamesTheContext() {
        assertThatThrownBy(() -> ContextRules.tablesOwnedByOneContext("com.example.mall.."))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capture group");
    }

    @Test
    void normalizesTableNames() {
        assertThat(ContextRules.normalize("T_ORDER")).isEqualTo("t_order");
        assertThat(ContextRules.normalize("`t_order`")).isEqualTo("t_order");
        assertThat(ContextRules.normalize("\"mall\".\"T_Order\"")).isEqualTo("t_order");
        assertThat(ContextRules.normalize(" mall.`t_order` ")).isEqualTo("t_order");
    }
}
