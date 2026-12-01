package io.curiousfixes.testbranch.spring.boot;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;

import java.util.List;

public final class TestBranchPostgreSqlContextCustomizerFactory implements ContextCustomizerFactory {
    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass,
                                                      List<ContextConfigurationAttributes> configAttributes) {
        TestBranchSpringPostgreSql annotation = AnnotatedElementUtils.findMergedAnnotation(
                testClass, TestBranchSpringPostgreSql.class);
        if (annotation == null) {
            return null;
        }
        if (annotation.baselineScript().isBlank()) {
            throw new IllegalArgumentException("@TestBranchSpringPostgreSql baselineScript must not be blank.");
        }
        return new TestBranchPostgreSqlContextCustomizer(
                testClass, annotation.baselineScript(), annotation.image(), annotation.baselineDatabaseName());
    }
}
