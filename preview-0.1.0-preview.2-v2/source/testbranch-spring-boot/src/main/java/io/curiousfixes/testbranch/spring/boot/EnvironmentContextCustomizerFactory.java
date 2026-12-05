package io.curiousfixes.testbranch.spring.boot;

import io.curiousfixes.testbranch.coordinator.EnvironmentSession;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.beans.factory.support.DefaultSingletonBeanRegistry;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.*;
import java.util.List;

public final class EnvironmentContextCustomizerFactory implements ContextCustomizerFactory {
    @Override public ContextCustomizer createContextCustomizer(Class<?> type, List<ContextConfigurationAttributes> attributes) {
        var config = AnnotatedElementUtils.findMergedAnnotation(type, TestBranchSpringEnvironment.class);
        if (config == null) return null;
        if (AnnotatedElementUtils.hasAnnotation(type, TestBranchSpringPostgreSql.class))
            throw new IllegalArgumentException("Choose one TestBranch Spring annotation.");
        if (config.baselineScript().isBlank()) throw new IllegalArgumentException("Baseline script is required.");
        return new Customizer(type, config.baselineScript(), List.of(config.kafkaTopics()), config.redis());
    }
    private record Customizer(Class<?> type, String script, List<String> topics, boolean redis) implements ContextCustomizer {
        @Override public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration merged) {
            EnvironmentSession session;
            try { session = EnvironmentSession.open(type, script, topics.toArray(String[]::new), redis); }
            catch (Exception e) { throw new IllegalStateException("Cannot acquire TestBranch environment.", e); }
            boolean installed = false;
            try {
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("testbranch-environment", session.properties()));
                var factory = context.getBeanFactory();
                if (!(factory instanceof DefaultSingletonBeanRegistry registry)) throw new IllegalStateException("Disposable registry is required.");
                String anchor = "testBranchEnvironmentLease";
                registry.registerSingleton(anchor, session);
                registry.registerDisposableBean(anchor, session::close);
                context.addBeanFactoryPostProcessor(beans -> {
                    for (String name : beans.getBeanDefinitionNames()) if (!name.equals(anchor)) beans.registerDependentBean(anchor, name);
                });
                installed = true;
            } finally {
                if (!installed) try { session.close(); } catch (Exception e) { throw new IllegalStateException("Environment installation cleanup failed.", e); }
            }
        }
    }
}
