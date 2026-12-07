package io.curiousfixes.testbranch.core;

import org.junit.jupiter.api.Test;
import java.lang.ref.Reference;
import java.lang.reflect.Modifier;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CleanupRetentionTest {
    @Test void repeatedCleanupDoesNotGrowProviderOwnedExceptionGraphs() throws Exception {
        var primary = new Exception("Provider reuses this original instance");
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        var environment = WorkerEnvironment.acquire(List.of(
                () -> () -> { if (fail.get()) throw new Exception("A distinct secondary failure each time"); },
                () -> () -> { if (fail.get()) throw primary; }));
        for (int i = 0; i < 2000; i++) {
            var thrown = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, environment::close);
            assertSame(primary, thrown.getCause());
            assertFalse(environment.isClosed());
            assertEquals(i + 1, environment.resources().getLast().cleanupAttempts());
        }
        assertEquals(0, primary.getSuppressed().length, "The ledger must not grow a provider-owned graph across retries");
        fail.set(false); environment.close(); assertTrue(environment.isClosed());
    }

    @Test void ownedLedgerHasNoStrongPathToOriginalThrowableGraphs() throws Exception {
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        AutoCloseable resource = () -> {
            if (fail.get()) {
                var a = new Exception("A private original message"); var b = new Exception("Cause cycle");
                a.initCause(b); b.initCause(a); throw a;
            }
        };
        var environment = WorkerEnvironment.acquire(List.of(() -> resource));
        var thrown = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, environment::close);
        // Compatibility while a caller still holds the original exception is preserved.
        assertSame(thrown.getCause(), environment.resources().getFirst().lastFailure());
        assertNoStrongThrowablePath(environment, Collections.newSetFromMap(new IdentityHashMap<>()));
        // Model referent reclamation explicitly; no timing/GC assumption is used for the fallback contract.
        assertEquals(1, clearWeakReferences(environment, Collections.newSetFromMap(new IdentityHashMap<>())));
        var detached = assertInstanceOf(WorkerEnvironment.DetachedCleanupFailure.class, environment.resources().getFirst().lastFailure());
        assertEquals(Exception.class.getName(), detached.firstFailureType());
        assertEquals(Exception.class.getName(), detached.latestFailureType());
        assertEquals(1, detached.failureCount());
        assertNull(detached.getCause()); assertEquals(0, detached.getSuppressed().length); assertEquals(0, detached.getStackTrace().length);
        assertFalse(detached.getMessage().contains("private"));
        assertSame(resource, environment.lease(0, AutoCloseable.class));
        fail.set(false); environment.close(); assertTrue(environment.isClosed());
    }

    private int clearWeakReferences(Object value, Set<Object> visited) throws Exception {
        if (value == null || !visited.add(value)) return 0;
        if (value instanceof Reference<?> reference) { reference.clear(); return 1; }
        int count = 0;
        if (value instanceof Iterable<?> items) {
            for (Object item : items) count += clearWeakReferences(item, visited);
        } else if (value.getClass().getPackageName().equals(WorkerEnvironment.class.getPackageName())) {
            for (var field : value.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                field.setAccessible(true); count += clearWeakReferences(field.get(value), visited);
            }
        }
        return count;
    }

    /** Inspect the retained ownership graph, without relying on nondeterministic GC or sleeps. */
    private void assertNoStrongThrowablePath(Object value, Set<Object> visited) throws Exception {
        if (value == null || !visited.add(value) || value instanceof Reference<?>) return;
        assertFalse(value instanceof Throwable, "The ownership ledger strongly retains a Throwable graph");
        if (value instanceof Iterable<?> items) {
            for (Object item : items) assertNoStrongThrowablePath(item, visited);
        } else if (value.getClass().getPackageName().equals(WorkerEnvironment.class.getPackageName())) {
            for (var field : value.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                field.setAccessible(true); assertNoStrongThrowablePath(field.get(value), visited);
            }
        }
    }
}
