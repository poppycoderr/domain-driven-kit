package com.ddk.cache.starter.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

/**
 * 缓存命中时不执行方法，方法里的 SQL 带着的租户条件和数据权限条件也就不起作用。两者开着而缓存不区分条目时在启动时说明：
 * 这样的配置不报错，结果是把一个租户或一个用户的数据交给另一个。
 */
public final class SharedEntriesCheck {

    private static final Logger log = LoggerFactory.getLogger(SharedEntriesCheck.class);

    private SharedEntriesCheck() {
    }

    public static void warn(Environment environment) {
        if (environment.getProperty("ddk.mybatis.tenant.enabled", Boolean.class, false)
                && environment.getProperty("ddk.cache.tenant-scoped") == null) {
            log.warn("Multi-tenancy is on, but cache entries are shared by all tenants: a cached result of one tenant is returned to the others. "
                    + "Set ddk.cache.tenant-scoped=true, or false if no cache holds tenant data");
        }
        if (environment.getProperty("ddk.mybatis.data-scope.enabled", Boolean.class, false)) {
            log.info("Data scope is on. A cached result is returned to every caller, whatever rows they may see: "
                    + "do not cache methods that read a table listed in ddk.mybatis.data-scope.tables");
        }
    }
}
