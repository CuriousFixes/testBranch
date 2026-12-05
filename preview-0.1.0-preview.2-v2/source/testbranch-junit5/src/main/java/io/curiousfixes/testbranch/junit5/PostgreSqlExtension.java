package io.curiousfixes.testbranch.junit5;

import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

final class PostgreSqlExtension implements BeforeAllCallback, AfterAllCallback, ParameterResolver {
    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(PostgreSqlExtension.class);
    private static final String RUNTIME_KEY = "runtime";
    private static final String LEASE_KEY = "lease";

    @Override
    public void beforeAll(ExtensionContext context) {
        lease(context);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        RuntimeHolder runtime = runtime(context);
        runtime.release(context.getRequiredTestClass());
    }

    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        Class<?> parameterType = parameterContext.getParameter().getType();
        return parameterType == PostgreSqlWorkerLease.class || parameterType == DataSource.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        PostgreSqlWorkerLease lease = lease(extensionContext);
        if (parameterContext.getParameter().getType() == DataSource.class) {
            return lease.dataSource();
        }
        return lease;
    }

    private static PostgreSqlWorkerLease lease(ExtensionContext context) {
        RuntimeHolder runtime = runtime(context);
        Class<?> testClass = context.getRequiredTestClass();
        ExtensionContext.Store classStore = context.getRoot().getStore(
                ExtensionContext.Namespace.create(PostgreSqlExtension.class, testClass));
        return classStore.getOrComputeIfAbsent(LEASE_KEY,
                key -> runtime.acquire(testClass), PostgreSqlWorkerLease.class);
    }

    private static RuntimeHolder runtime(ExtensionContext context) {
        TestBranchPostgreSql annotation = context.getRequiredTestClass()
            .getAnnotation(TestBranchPostgreSql.class);
        if (annotation == null) {
            throw new IllegalStateException("Missing @TestBranchPostgreSql on "
                + context.getRequiredTestClass().getName() + ".");
        }
        Configuration configuration = configuration(context.getRequiredTestClass(), annotation);
        ExtensionContext.Store rootStore = context.getRoot().getStore(NAMESPACE);
        RuntimeHolder runtime = rootStore.getOrComputeIfAbsent(
                RUNTIME_KEY, key -> new RuntimeHolder(configuration), RuntimeHolder.class);
        if (!runtime.configuration.equals(configuration)) {
            throw new IllegalStateException("All @TestBranchPostgreSql classes in one JUnit test plan "
                    + "must use the same baseline script, image, and baseline database name.");
        }
        return runtime;
    }

    private static Configuration configuration(Class<?> testClass, TestBranchPostgreSql annotation) {
        String resourceName = annotation.baselineScript();
        if (resourceName == null || resourceName.isBlank()) {
            throw new IllegalArgumentException("@TestBranchPostgreSql baselineScript must not be blank.");
        }
        String resourcePath = resourceName.startsWith("/") ? resourceName : "/" + resourceName;
        try (InputStream input = testClass.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IllegalArgumentException("Baseline SQL resource '" + resourceName
                        + "' was not found from test class " + testClass.getName() + ".");
            }
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            if (sql.isBlank()) {
                throw new IllegalArgumentException("Baseline SQL resource '" + resourceName + "' is empty.");
            }
            return new Configuration(annotation.image(), annotation.baselineDatabaseName(), sql);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read baseline SQL resource '" + resourceName + "'.", exception);
        }
    }

    private record Configuration(String image, String baselineDatabaseName, String baselineSql) {
        private Configuration {
            Objects.requireNonNull(image);
            Objects.requireNonNull(baselineDatabaseName);
            Objects.requireNonNull(baselineSql);
        }
    }

    private static final class RuntimeHolder implements AutoCloseable {
        private final Configuration configuration;
        private final PostgreSqlTestBranch manager;
        private final ConcurrentMap<Class<?>, PostgreSqlWorkerLease> leases = new ConcurrentHashMap<>();

        private RuntimeHolder(Configuration configuration) {
            this.configuration = configuration;
            var builder = PostgreSqlTestBranch.builder().baselineDatabaseName(configuration.baselineDatabaseName());
            if (!configuration.image().isBlank()) builder.image(configuration.image());
            PostgreSqlTestBranch createdManager = builder.start();
            try {
                createdManager.initializeBaseline(configuration.baselineSql());
                this.manager = createdManager;
            } catch (RuntimeException exception) {
                try {
                    createdManager.close();
                } catch (RuntimeException cleanupException) {
                    exception.addSuppressed(cleanupException);
                }
                throw exception;
            }
        }

        private PostgreSqlWorkerLease acquire(Class<?> testClass) {
            return leases.computeIfAbsent(testClass,
                    type -> manager.acquire(type.getName().replace('.', '-')));
        }

        private void release(Class<?> testClass) {
            PostgreSqlWorkerLease lease = leases.get(testClass);
            if (lease != null) {
                lease.close();
                leases.remove(testClass, lease);
            }
        }

        @Override
        public void close() {
            manager.close();
            leases.clear();
        }
    }
}
