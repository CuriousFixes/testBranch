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
        PostgreSqlTestBranch manager = PostgreSqlTestBranch.builder()
                .image(configuration.image())
                .baselineDatabaseName(configuration.baselineDatabaseName())
                .start();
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
        boolean closeRuntime = false;
        synchronized (LOCK) {
            entry.contextCount--;
            if (entry.contextCount == 0 && RUNTIMES.remove(configuration, entry)) {
                closeRuntime = true;
            }
        }
        if (closeRuntime) {
            try {
                entry.manager.close();
            } catch (RuntimeException cleanupException) {
                originalFailure.addSuppressed(cleanupException);
            }
        }
    }

    private static void releaseEntry(Configuration configuration, RuntimeEntry entry) {
        boolean closeRuntime = false;
        synchronized (LOCK) {
            entry.contextCount--;
            if (entry.contextCount == 0 && RUNTIMES.remove(configuration, entry)) {
                closeRuntime = true;
            }
        }
        if (closeRuntime) {
            entry.manager.close();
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

        private RuntimeEntry(PostgreSqlTestBranch manager) {
            this.manager = manager;
        }
    }

    static final class ContextLease implements AutoCloseable {
        private final Configuration configuration;
        private final RuntimeEntry entry;
        private final PostgreSqlWorkerLease lease;
        private final AtomicBoolean closed = new AtomicBoolean();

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
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            RuntimeException failure = null;
            try {
                lease.close();
            } catch (RuntimeException exception) {
                failure = exception;
            }
            if (failure == null) {
                releaseEntry(configuration, entry);
            } else {
                releaseEntry(configuration, entry, failure);
                throw failure;
            }
        }
    }
}
