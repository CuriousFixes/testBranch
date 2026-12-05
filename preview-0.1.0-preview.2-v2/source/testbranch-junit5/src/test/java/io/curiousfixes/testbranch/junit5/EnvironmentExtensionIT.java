package io.curiousfixes.testbranch.junit5;
import io.curiousfixes.testbranch.coordinator.RemoteWorkerLease;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
class EnvironmentExtensionIT {
    static final CountDownLatch READY = new CountDownLatch(2);
    static final Map<String,String> DBS = new ConcurrentHashMap<>();
    @Test void parallelClassScopedMultiProviderLeaseInjection() {
        var request = LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectClass(One.class), DiscoverySelectors.selectClass(Two.class))
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
                .configurationParameter("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2").build();
        var listener = new SummaryGeneratingListener(); LauncherFactory.create().execute(request, listener);
        listener.getSummary().getFailures().forEach(f -> f.getException().printStackTrace());
        assertEquals(2,listener.getSummary().getTestsSucceededCount());
        assertEquals(2,new HashSet<>(DBS.values()).size());
    }
    @TestBranchEnvironment(baselineScript="/testbranch-baseline.sql", kafkaTopics={"orders"}, redis=true)
    static abstract class Worker {
        @Test void injectedClassLease(RemoteWorkerLease lease) throws Exception {
            READY.countDown(); assertTrue(READY.await(60,TimeUnit.SECONDS));
            DBS.put(getClass().getName(),lease.databaseName());
            try(var connection=DriverManager.getConnection(lease.jdbcUrl(),lease.username(),lease.password())) {
                assertEquals(lease.databaseName(),connection.getCatalog());
            }
            assertNotNull(lease.environment().topics().get("orders"));
            assertTrue(lease.environment().redisPort()>0);
        }
    }
    static class One extends Worker { }
    static class Two extends Worker { }
}
