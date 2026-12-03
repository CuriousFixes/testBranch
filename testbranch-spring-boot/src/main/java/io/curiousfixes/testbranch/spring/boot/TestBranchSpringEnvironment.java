package io.curiousfixes.testbranch.spring.boot;

import java.lang.annotation.*;

/** Isolated PostgreSQL/Kafka/Redis properties configured before Spring refresh. */
@Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME) @Inherited
public @interface TestBranchSpringEnvironment {
    String baselineScript();
    String[] kafkaTopics() default {};
    boolean redis() default false;
}
