package com.example.mall;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * 用 Spring Modulith 检查模块边界：四个顶层包各是一个模块，只能引用别的模块顶层包里的类型，模块之间不能成环。
 * <p>
 * {@link ArchitectureTest} 只禁止三个上下文直接互相引用；经由 {@code platform} 的依赖，例如 {@code platform} 里的
 * {@code @Configuration} 用订单的仓储装配一个 Bean 交给库存，在那里不算违规，在这里会报出来。
 */
class ModularityTest {

    @Test
    void modulesRespectTheirBoundaries() {
        ApplicationModules.of(MallApplication.class).verify();
    }
}
