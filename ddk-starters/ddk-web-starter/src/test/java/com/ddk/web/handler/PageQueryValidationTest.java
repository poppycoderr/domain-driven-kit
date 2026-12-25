package com.ddk.web.handler;

import com.ddk.core.page.PageQuery;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("分页入参的校验")
class PageQueryValidationTest {

    @Test
    @DisplayName("检查每一个排序方向，指出是哪一个不对")
    void checksEverySortOrder() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            PageQuery query = new PageQuery().addSort("title", "asc").addSort("id", "sideways");

            assertThat(factory.getValidator().validate(query)).singleElement()
                    .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("sorts[1].sortOrder"));
        }
    }
}
