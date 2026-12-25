package com.ddk.core.page;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.Data;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用分页查询对象（纯 POJO，不依赖任何持久层框架）
 * <p>
 * 每页条数有两处上限：{@link #setPageSize} 把超出 {@link #DEFAULT_MAX_PAGE_SIZE}（200）的值静默截到 200，
 * {@code ddk-mybatis-starter} 的 {@code ddk.mybatis.max-page-size}（默认 500）又截一次，实际生效的是两者中较小的那个。
 * 所以把 {@code max-page-size} 调到 200 以上，对经过 {@code PageQuery} 的查询没有作用。
 *
 * @author Elijah Du
 * @date 2025/2/8
 */
@Data
public class PageQuery {

    public static final Long DEFAULT_MAX_PAGE_SIZE = 200L;

    @Min(value = 1, message = "页码不能小于1")
    private Long pageNum = 1L;

    @Min(value = 1, message = "每页数量不能小于1")
    private Long pageSize = 10L;

    private @Nullable List<@Valid Sort> sorts;

    public PageQuery addSort(String field, String order) {
        if (sorts == null) {
            sorts = new ArrayList<>();
        }
        sorts.add(Sort.of(field, order));
        return this;
    }

    public void setPageSize(@Nullable Long pageSize) {
        if (pageSize == null) {
            this.pageSize = 10L;
            return;
        }
        this.pageSize = Math.min(Math.max(pageSize, 1L), DEFAULT_MAX_PAGE_SIZE);
    }
}
