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

    /** Blank selects the packaged, locally built patched image. */
    String image() default "";

    String baselineDatabaseName() default "testbranch_baseline";
}
