package io.curiousfixes.testbranch.junit5;

import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ExtendWith(PostgreSqlExtension.class)
public @interface TestBranchPostgreSql {
    String baselineScript();

    /** Blank selects the packaged, locally built patched image. */
    String image() default "";

    String baselineDatabaseName() default "testbranch_baseline";
}
