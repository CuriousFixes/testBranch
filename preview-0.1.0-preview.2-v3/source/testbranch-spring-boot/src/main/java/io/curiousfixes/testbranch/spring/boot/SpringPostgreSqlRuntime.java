package io.curiousfixes.testbranch.spring.boot;

import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

final class SpringPostgreSqlRuntime {
    private static final Object LOCK = new Object();
    private static final Map<Configuration, RuntimeEntry> RUNTIMES = new HashMap<>();

    private SpringPostgreSqlRuntime() {
    }

    static ContextLease acquire(Configuration configuration, String workerName) {
        RuntimeEntry entry;
        synchronized (LOCK) {
            entry = RUNTIMES.get(configuration);
            if (entry != null && entry.closing && entry.contextCount == 0) {
                entry.manager.close();
                RUNTIMES.remove(configuration, entry);
                entry = null;
            }
            if (entry == null) {
                entry = new RuntimeEntry(start(configuration));
                RUNTIMES.put(configuration, entry);
            }
            entry.contextCount++;
        }

        try {
            PostgreSqlWorkerLease lease = entry.manager.acquire(workerName);
            return new ContextLease(configuration, entry, lease);
        } catch (RuntimeException exception) {
            releaseEntry(configuration, entry, exception);
            throw exception;
        }
    }

    private static PostgreSqlTestBranch start(Configuration configuration) {
        var builder = PostgreSqlTestBranch.builder().baselineDatabaseName(configuration.baselineDatabaseName());
        if (!configuration.image().isBlank()) builder.image(configuration.image());
        PostgreSqlTestBranch manager = builder.start();
        try {
            manager.initializeBaseline(configuration.baselineSql());
            return manager;
        } catch (RuntimeException exception) {
            try {
                manager.close();
            } catch (RuntimeException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    private static void releaseEntry(Configuration configuration, RuntimeEntry entry,
                                     RuntimeException originalFailure) {
        try { releaseEntry(configuration, entry, true); }
        catch (RuntimeException cleanupException) { originalFailure.addSuppressed(cleanupException); }
    }

    private static void releaseEntry(Configuration configuration, RuntimeEntry entry, boolean decrement) {
        synchronized (LOCK) {
            if (decrement) entry.contextCount--;
            if (entry.contextCount == 0) {
                entry.closing = true;
                entry.manager.close();
                RUNTIMES.remove(configuration, entry);
            }
        }
    }

    record Configuration(String image, String baselineDatabaseName, String baselineSql) {
        Configuration {
            Objects.requireNonNull(image);
            Objects.requireNonNull(baselineDatabaseName);
            Objects.requireNonNull(baselineSql);
        }
    }

    private static final class RuntimeEntry {
        private final PostgreSqlTestBranch manager;
        private int contextCount;
        private boolean closing;

        private RuntimeEntry(PostgreSqlTestBranch manager) {
            this.manager = manager;
        }
    }

    static final class ContextLease implements AutoCloseable {
        private final Configuration configuration;
        private final RuntimeEntry entry;
        private final PostgreSqlWorkerLease lease;
        private boolean closed, leaseReleased, referenceReleased;

        private ContextLease(Configuration configuration, RuntimeEntry entry, PostgreSqlWorkerLease lease) {
            this.configuration = configuration;
            this.entry = entry;
            this.lease = lease;
        }

        DataSource dataSource() {
            return lease.dataSource();
        }

        String jdbcUrl() {
            return lease.jdbcUrl();
        }

        String username() {
            return lease.roleName();
        }

        String password() {
            return lease.dataSource().getPassword();
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            if (!leaseReleased) { lease.close(); leaseReleased = true; }
            boolean decrement = !referenceReleased;
            referenceReleased = true;
            releaseEntry(configuration, entry, decrement);
            closed = true;
        }
    }
}
