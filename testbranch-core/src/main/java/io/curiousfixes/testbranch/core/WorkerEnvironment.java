package io.curiousfixes.testbranch.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.lang.ref.WeakReference;

/** Resource ledger with serialized reverse-order cleanup and retryable compensation. */
public final class WorkerEnvironment implements AutoCloseable {
    private final List<Entry> ledger = new ArrayList<>();
    private boolean closing;
    private boolean closed;
    private WorkerEnvironment() { }

    public static WorkerEnvironment acquire(List<ResourceProvider> providers) throws Exception {
        List<ResourceProvider> plan = List.copyOf(Objects.requireNonNull(providers));
        WorkerEnvironment environment = new WorkerEnvironment();
        for (int index = 0; index < plan.size(); index++) {
            try {
                environment.ledger.add(new Entry(Objects.requireNonNull(plan.get(index).acquire(),
                        "Provider returned no resource")));
            } catch (Exception cause) {
                WorkerEnvironmentException failure = new WorkerEnvironmentException(
                        "Environment acquisition failed at provider-" + index + ".", cause, environment);
                try { environment.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        return environment;
    }

    /** Prefer lease(index, type), which validates the type at the lookup boundary. */
    @Deprecated
    public synchronized <T extends AutoCloseable> T lease(int index) {
        @SuppressWarnings("unchecked") T lease = (T) ledger.get(index).resource;
        return lease;
    }
    public synchronized <T extends AutoCloseable> T lease(int index, Class<T> type) {
        return Objects.requireNonNull(type).cast(ledger.get(index).resource);
    }
    public synchronized int leaseCount() { return ledger.size(); }
    /** True only after all recorded resources have successfully released. */
    public synchronized boolean isClosed() { return closed; }
    public synchronized List<ResourceSnapshot> resources() {
        List<ResourceSnapshot> snapshots = new ArrayList<>();
        for (int i = 0; i < ledger.size(); i++) {
            Entry entry = ledger.get(i);
            snapshots.add(new ResourceSnapshot(i, entry.resource.getClass().getName(), entry.state,
                    entry.attempts, entry.lastFailure()));
        }
        return List.copyOf(snapshots);
    }

    /** Concurrent calls serialize. A later call retries only resources with unverified cleanup. */
    @Override public synchronized void close() throws Exception {
        if (closed) return;
        if (closing) throw new IllegalStateException("Reentrant environment cleanup is not supported.");
        closing = true;
        List<String> unresolved = new ArrayList<>();
        Exception first = null;
        List<Exception> secondary = new ArrayList<>();
        var observed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Exception, Boolean>());
        try {
            for (int i = ledger.size() - 1; i >= 0; i--) {
                Entry entry = ledger.get(i);
                if (entry.state == ResourceState.RELEASED) continue;
                entry.state = ResourceState.CLEANUP_PENDING;
                entry.attempts++;
                try {
                    entry.resource.close();
                    entry.state = ResourceState.RELEASED;
                    entry.clearFailure();
                } catch (Exception failure) {
                    // AutoCloseable cannot prove whether a failing close partially succeeded.
                    entry.state = ResourceState.AMBIGUOUS;
                    entry.recordFailure(failure);
                    unresolved.add("provider-" + i);
                    if (observed.add(failure)) {
                        if (first == null) first = failure; else secondary.add(failure);
                    }
                }
            }
            closed = unresolved.isEmpty();
            if (first != null) {
                WorkerEnvironmentException failure = new WorkerEnvironmentException(
                        "Environment cleanup remains pending; retry environment.close().", first, this);
                failure.addSuppressed(new UnresolvedResourcesException(unresolved));
                // Aggregate on our fresh wrapper. Never append each retry's exceptions to an object owned by a provider.
                for (Exception cause : secondary) failure.addSuppressed(cause);
                throw failure;
            }
        } finally { closing = false; }
    }

    public enum ResourceState { ACTIVE, RELEASED, CLEANUP_PENDING, AMBIGUOUS }
    /** The caller may retain this returned snapshot. The ledger itself only weakly references original failures.
     * If the caller/provider no longer holds the original, lastFailure is a detached bounded type summary.
     */
    public record ResourceSnapshot(int index, String resourceType, ResourceState state,
                                   int cleanupAttempts, Throwable lastFailure) { }
    private static final class Entry {
        final AutoCloseable resource;
        ResourceState state = ResourceState.ACTIVE;
        int attempts;
        WeakReference<Throwable> failure;
        String firstFailureType, latestFailureType;
        long failureCount;
        Entry(AutoCloseable resource) { this.resource = resource; }
        void recordFailure(Throwable original) {
            String type = original.getClass().getName();
            latestFailureType = type.substring(0, Math.min(256, type.length()));
            if (firstFailureType == null) firstFailureType = latestFailureType;
            if (failureCount != Long.MAX_VALUE) failureCount++;
            failure = new WeakReference<>(original);
        }
        Throwable lastFailure() {
            if (failure == null) return null;
            Throwable original = failure.get();
            return original != null ? original : new DetachedCleanupFailure(firstFailureType, latestFailureType, failureCount);
        }
        void clearFailure() { failure = null; firstFailureType = null; latestFailureType = null; failureCount = 0; }
    }
    /** Bounded diagnostic fallback, with no original Throwable, message, stack or suppressed graph. */
    public static final class DetachedCleanupFailure extends Exception {
        private final String firstFailureType, latestFailureType;
        private final long failureCount;
        private DetachedCleanupFailure(String first, String latest, long count) {
            super("Cleanup failure type: " + latest + "; first type: " + first + "; attempts with failure: " + count, null, false, false);
            firstFailureType = first; latestFailureType = latest; failureCount = count;
        }
        public String firstFailureType() { return firstFailureType; }
        public String latestFailureType() { return latestFailureType; }
        public long failureCount() { return failureCount; }
    }
    public static final class WorkerEnvironmentException extends Exception {
        private final WorkerEnvironment environment;
        WorkerEnvironmentException(String message, Throwable cause, WorkerEnvironment environment) {
            super(message, cause); this.environment = environment;
        }
        /** Retains actual resource handles, including when acquisition compensation failed. */
        public WorkerEnvironment environment() { return environment; }
    }
    public static final class UnresolvedResourcesException extends Exception {
        UnresolvedResourcesException(List<String> unresolved) { super("Unresolved resources: " + String.join(", ", unresolved)); }
    }
}
