package io.curiousfixes.testbranch.spring.boot;

import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import org.springframework.beans.factory.support.DefaultSingletonBeanRegistry;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.MergedContextConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

final class TestBranchPostgreSqlContextCustomizer implements ContextCustomizer {
    private final Class<?> testClass;
    private final String baselineScript;
    private final String image;
    private final String baselineDatabaseName;

    TestBranchPostgreSqlContextCustomizer(Class<?> testClass, String baselineScript,
                                          String image, String baselineDatabaseName) {
        this.testClass = testClass;
        this.baselineScript = baselineScript;
        this.image = image;
        this.baselineDatabaseName = baselineDatabaseName;
    }

    @Override
    public void customizeContext(ConfigurableApplicationContext context,
                                 MergedContextConfiguration mergedConfig) {
        String baselineSql = loadBaselineSql();
        SpringPostgreSqlRuntime.ContextLease lease = SpringPostgreSqlRuntime.acquire(
                new SpringPostgreSqlRuntime.Configuration(image, baselineDatabaseName, baselineSql),
                testClass.getName());
        boolean installed = false;
        try {
            Map<String, Object> properties = Map.of(
                    "spring.datasource.url", lease.jdbcUrl(),
                    "spring.datasource.username", lease.username(),
                    "spring.datasource.password", lease.password());
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("testbranch-postgresql", properties));
            if (!(context.getBeanFactory() instanceof DefaultSingletonBeanRegistry registry)) {
                throw new IllegalStateException("TestBranch requires a Spring bean factory that supports disposable bean registration.");
            }
            String anchor = "testBranchPostgreSqlLease-" + Integer.toUnsignedString(testClass.getName().hashCode());
            registry.registerDisposableBean(anchor, lease::close);
            context.addBeanFactoryPostProcessor(factory -> {
                for (String name : factory.getBeanDefinitionNames()) if (!name.equals(anchor)) factory.registerDependentBean(anchor, name);
            });
            installed = true;
        } finally {
            if (!installed) {
                lease.close();
            }
        }
    }

    private String loadBaselineSql() {
        String resourcePath = baselineScript.startsWith("/") ? baselineScript : "/" + baselineScript;
        try (InputStream input = testClass.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IllegalArgumentException("Baseline SQL resource '" + baselineScript
                        + "' was not found from test class " + testClass.getName() + ".");
            }
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            if (sql.isBlank()) {
                throw new IllegalArgumentException("Baseline SQL resource '" + baselineScript + "' is empty.");
            }
            return sql;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read baseline SQL resource '" + baselineScript + "'.", exception);
        }
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TestBranchPostgreSqlContextCustomizer that)) {
            return false;
        }
        return testClass.equals(that.testClass)
                && baselineScript.equals(that.baselineScript)
                && image.equals(that.image)
                && baselineDatabaseName.equals(that.baselineDatabaseName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(testClass, baselineScript, image, baselineDatabaseName);
    }
}
