package io.curiousfixes.testbranch.junit5;
import java.lang.annotation.*;
import org.junit.jupiter.api.extension.ExtendWith;
@Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME) @Inherited
@ExtendWith(EnvironmentExtension.class)
public @interface TestBranchEnvironment {
    String baselineScript();
    String[] kafkaTopics() default {};
    boolean redis() default false;
}
