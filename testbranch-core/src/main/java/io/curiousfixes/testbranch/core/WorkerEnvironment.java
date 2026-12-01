package io.curiousfixes.testbranch.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WorkerEnvironment implements AutoCloseable {
    private final Deque<AutoCloseable> acquired = new ArrayDeque<>();
    private final List<AutoCloseable> acquisitionOrder = new ArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    private WorkerEnvironment() {
    }

    public static WorkerEnvironment acquire(List<ResourceProvider> providers) throws Exception {
        Objects.requireNonNull(providers, "providers");
        WorkerEnvironment environment = new WorkerEnvironment();
        List<String> unresolved = new ArrayList<>();
        Exception firstFailure = null;

        for (int index = 0; index < providers.size(); index++) {
            String providerName = "provider-" + index;
            try {
                AutoCloseable lease = Objects.requireNonNull(
                        providers.get(index).acquire(), "provider " + providerName
                                + " returned no resource");
                environment.acquired.push(lease);
                environment.acquisitionOrder.add(lease);
            } catch (Exception exception) {
                firstFailure = exception;
                unresolved.clear();
                environment.compensate(unresolved);
                WorkerEnvironmentException failure = new WorkerEnvironmentException(
                        "Worker environment provisioning failed at " + providerName
                                + " after reverse-order compensation.", exception);
                if (!unresolved.isEmpty()) {
                    failure.addSuppressed(new UnresolvedResourcesException(unresolved));
                }
                throw failure;
            }
        }
        environment.closed.set(false);
        return environment;
    }

    public <T extends AutoCloseable> T lease(int index) {
        if (index < 0 || index >= acquisitionOrder.size()) {
            throw new IndexOutOfBoundsException("Environment lease index out of range: " + index);
        }
        @SuppressWarnings("unchecked")
        T lease = (T) acquisitionOrder.get(index);
        return lease;
    }

    public int leaseCount() {
        return acquisitionOrder.size();
    }

    public boolean isClosed() {
        return closed.get();
    }

    private void compensate(List<String> unresolved) {
        while (!acquired.isEmpty()) {
            AutoCloseable lease = acquired.pop();
            try {
                lease.close();
            } catch (Exception exception) {
                unresolved.add(lease.getClass().getName() + ": "
                        + (exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage()));
            }
        }
        closed.set(true);
    }

    @Override
    public void close() throws Exception {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Exception firstFailure = null;
        List<String> unresolved = new ArrayList<>();
        while (!acquired.isEmpty()) {
            AutoCloseable lease = acquired.pop();
            try {
                lease.close();
            } catch (Exception exception) {
                unresolved.add(lease.getClass().getName() + ": "
                        + (exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage()));
                if (firstFailure == null) {
                    firstFailure = exception;
                } else {
                    firstFailure.addSuppressed(exception);
                }
            }
        }
        if (firstFailure != null) {
            WorkerEnvironmentException failure = new WorkerEnvironmentException(
                    "Worker environment cleanup failed for one or more resources.", firstFailure);
            if (!unresolved.isEmpty()) {
                failure.addSuppressed(new UnresolvedResourcesException(unresolved));
            }
            throw failure;
        }
    }

    public static final class WorkerEnvironmentException extends Exception {
        WorkerEnvironmentException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class UnresolvedResourcesException extends Exception {
        UnresolvedResourcesException(List<String> unresolved) {
            super("Unresolved resources: " + String.join("; ", unresolved));
        }
    }
}
