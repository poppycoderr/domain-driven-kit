package com.baomidou.mybatisplus.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 测试替身：只为让规则按全限定名匹配到 MyBatis-Plus 的 {@code @TableName}，不引入 MyBatis-Plus 本身。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TableName {

    String value() default "";

    String schema() default "";
}
