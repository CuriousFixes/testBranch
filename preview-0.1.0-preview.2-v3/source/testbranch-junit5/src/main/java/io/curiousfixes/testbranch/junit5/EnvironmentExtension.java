package io.curiousfixes.testbranch.junit5;
import io.curiousfixes.testbranch.coordinator.*;
import org.junit.jupiter.api.extension.*;
final class EnvironmentExtension implements BeforeAllCallback, AfterAllCallback, ParameterResolver {
    private static final ExtensionContext.Namespace NS = ExtensionContext.Namespace.create(EnvironmentExtension.class);
    private static EnvironmentSession session(ExtensionContext context) {
        while (context.getTestMethod().isPresent()) context = context.getParent().orElseThrow();
        final Class<?> type = context.getRequiredTestClass();
        return context.getStore(NS).getOrComputeIfAbsent("session", key -> {
            var annotation = type.getAnnotation(TestBranchEnvironment.class);
            try { return EnvironmentSession.open(type, annotation.baselineScript(), annotation.kafkaTopics(), annotation.redis()); }
            catch (Exception e) { throw new ExtensionConfigurationException("Cannot acquire environment.", e); }
        }, EnvironmentSession.class);
    }
    @Override public void beforeAll(ExtensionContext context) { session(context); }
    @Override public void afterAll(ExtensionContext context) throws Exception { session(context).close(); }
    @Override public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        return parameter.getParameter().getType() == RemoteWorkerLease.class;
    }
    @Override public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        // Method extension contexts inherit the class-scoped session stored by beforeAll.
        return session(context).lease();
    }
}
