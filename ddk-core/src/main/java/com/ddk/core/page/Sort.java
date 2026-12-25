package com.ddk.core.page;

import jakarta.validation.constraints.Pattern;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * 排序配置
 *
 * @author Elijah Du
 * @date 2025/2/8
 */
@Data
@Builder
@NoArgsConstructor
public class Sort {

    /** 排序字段 */
    private String sortField;

    /** 排序方向 */
    @Pattern(regexp = "^(ASC|DESC)$", message = "排序方向必须为 ASC 或 DESC")
    private String sortOrder;

    /**
     * Jackson 从请求体创建对象时走这里，不经过 setter，所以方向在这里也要统一。
     */
    public Sort(String sortField, @Nullable String sortOrder) {
        this.sortField = sortField;
        this.sortOrder = normalize(sortOrder);
    }

    public static Sort of(String sortField, String sortOrder) {
        return Sort.builder()
                .sortField(sortField)
                .sortOrder(sortOrder)
                .build();
    }

    public void setSortOrder(String sortOrder) {
        this.sortOrder = normalize(sortOrder);
    }

    private static String normalize(@Nullable String sortOrder) {
        return sortOrder == null ? "ASC" : sortOrder.toUpperCase(Locale.ROOT);
    }
}
