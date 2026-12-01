package io.curiousfixes.testbranch.spring.boot;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TestBranchSpringPostgreSql {
    String baselineScript();

    String image() default "postgres:16-alpine";

    String baselineDatabaseName() default "testbranch_baseline";
}
