package io.curiousfixes.testbranch.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class WorkerEnvironmentTest {
    private static final class NamedResource implements AutoCloseable {
        @Override public void close() { }
    }

    @Test void leaseLookupPreservesIdentityTypeAndRetainedRegistry() throws Exception {
        var first = new NamedResource();
        AutoCloseable second = () -> { };
        try (var environment = WorkerEnvironment.acquire(List.of(() -> first, () -> second))) {
            assertEquals(2, environment.leaseCount());
            assertSame(first, environment.lease(0, NamedResource.class));
            assertSame(second, environment.lease(1));
            assertThrows(ClassCastException.class, () -> environment.lease(1, NamedResource.class));
            assertThrows(IndexOutOfBoundsException.class, () -> environment.lease(2, NamedResource.class));
            assertThrows(NullPointerException.class, () -> environment.lease(0, null));
            assertEquals(first.getClass().getName(), environment.resources().getFirst().resourceType());
            assertEquals(0, environment.resources().getFirst().cleanupAttempts());
            assertNull(environment.resources().getFirst().lastFailure());
            environment.close();
            assertSame(first, environment.lease(0, NamedResource.class));
            assertEquals(2, environment.leaseCount());
        }
    }

    @Test void acquisitionFailurePreservesOriginalAndSuppressedCompensationFailures() throws Exception {
        var acquisition = new IllegalStateException("acquisition");
        var cleanup = new Exception("cleanup");
        var failCleanup = new java.util.concurrent.atomic.AtomicBoolean(true);
        var failure = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, () -> WorkerEnvironment.acquire(List.of(
                () -> () -> { if (failCleanup.get()) throw cleanup; }, () -> { throw acquisition; })));
        assertSame(acquisition, failure.getCause());
        assertEquals(1, failure.getSuppressed().length);
        var compensation = (WorkerEnvironment.WorkerEnvironmentException) failure.getSuppressed()[0];
        assertSame(failure.environment(), compensation.environment());
        assertSame(cleanup, compensation.getCause());
        assertEquals(1, compensation.getSuppressed().length);
        assertTrue(compensation.getSuppressed()[0] instanceof WorkerEnvironment.UnresolvedResourcesException);
        assertTrue(compensation.getSuppressed()[0].getMessage().contains("provider-0"));
        assertSame(cleanup, failure.environment().resources().getFirst().lastFailure());
        failCleanup.set(false); failure.environment().close();
        assertTrue(failure.environment().isClosed());
    }

    @Test void cleanupFailureExposesEveryCauseAndUnresolvedResource() throws Exception {
        Exception first = new Exception("first"), second = new Exception("second");
        var failing = new java.util.concurrent.atomic.AtomicBoolean(true);
        var environment = WorkerEnvironment.acquire(List.of(
                () -> () -> { if (failing.get()) throw first; }, () -> () -> { if (failing.get()) throw second; }));
        var failure = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, environment::close);
        assertSame(second, failure.getCause());
        assertEquals(0, second.getSuppressed().length, "Provider-owned exceptions must not be mutated on every retry");
        assertEquals(2, failure.getSuppressed().length);
        assertSame(first, failure.getSuppressed()[1], "Every original secondary cause is exposed on the fresh aggregate");
        String unresolved = failure.getSuppressed()[0].getMessage();
        assertTrue(unresolved.contains("provider-0") && unresolved.contains("provider-1"));
        assertFalse(environment.isClosed());
        assertSame(first, environment.resources().get(0).lastFailure());
        assertSame(second, environment.resources().get(1).lastFailure());
        failing.set(false); environment.close();
        assertTrue(environment.isClosed());
        assertTrue(environment.resources().stream().allMatch(resource -> resource.lastFailure() == null));
    }

    @Test void sharedFailureInstanceDoesNotCauseSelfSuppressionOrLoseCleanup() throws Exception {
        var shared = new Exception("same provider failure instance");
        var failing = new java.util.concurrent.atomic.AtomicBoolean(true);
        var successful = new AtomicInteger();
        var environment = WorkerEnvironment.acquire(List.of(
                () -> () -> { if (failing.get()) throw shared; },
                () -> () -> { if (failing.get()) throw shared; },
                () -> () -> successful.incrementAndGet()));
        var failure = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, environment::close);
        assertSame(shared, failure.getCause());
        assertEquals(0, shared.getSuppressed().length);
        assertEquals(1, successful.get());
        assertEquals(3, environment.resources().size());
        failing.set(false); environment.close();
        assertTrue(environment.isClosed());
        assertEquals(1, successful.get());
    }

    @Test
    void failedCleanupRetainsHandleAndRetriesOnlyFailures() throws Exception {
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        var environment = WorkerEnvironment.acquire(List.of(
                () -> () -> first.incrementAndGet(),
                () -> () -> { if (second.incrementAndGet() == 1) throw new Exception("transient"); }));
        assertThrows(WorkerEnvironment.WorkerEnvironmentException.class, environment::close);
        assertTrue(!environment.isClosed());
        assertEquals(WorkerEnvironment.ResourceState.AMBIGUOUS, environment.resources().get(1).state());
        assertEquals(1, environment.resources().get(1).cleanupAttempts());
        environment.close();
        assertTrue(environment.isClosed());
        assertEquals(1, first.get());
        assertEquals(2, second.get());
        assertEquals(2, environment.resources().get(1).cleanupAttempts());
    }

    @Test
    void failedAcquisitionExposesRetryableCompensationLedger() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        var failure = assertThrows(WorkerEnvironment.WorkerEnvironmentException.class,
                () -> WorkerEnvironment.acquire(List.of(
                        () -> () -> { if (attempts.incrementAndGet() == 1) throw new Exception("cleanup failed"); },
                        () -> { throw new Exception("acquire failed"); })));
        assertTrue(!failure.environment().isClosed());
        failure.environment().close();
        assertTrue(failure.environment().isClosed());
        assertEquals(2, attempts.get());
    }

    @Test
    void concurrentCloseSerializesWithoutRepeatingSuccessfulCleanup() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        var environment = WorkerEnvironment.acquire(List.of(() -> () -> attempts.incrementAndGet()));
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int n = 0; n < 8; n++) futures.add(executor.submit(() -> { environment.close(); return null; }));
            for (var future : futures) future.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(1, attempts.get());
        assertTrue(environment.isClosed());
    }

    @Test
    void closesPreviouslyAcquiredResourcesInReverseOrder() throws Exception {
        List<String> closeOrder = new ArrayList<>();
        try (WorkerEnvironment environment = WorkerEnvironment.acquire(List.of(
                () -> closeable("postgres", closeOrder),
                () -> closeable("kafka", closeOrder),
                () -> closeable("redis", closeOrder)))) {
            assertTrue(!environment.isClosed());
        }
        assertEquals(List.of("redis", "kafka", "postgres"), closeOrder);
    }

    @Test
    void partialAcquisitionCompensatesInReverseOrder() {
        List<String> closeOrder = new ArrayList<>();
        AtomicInteger failureStep = new AtomicInteger();
        WorkerEnvironment.WorkerEnvironmentException failure = assertThrows(
                WorkerEnvironment.WorkerEnvironmentException.class,
                () -> WorkerEnvironment.acquire(List.of(
                        () -> closeable("postgres", closeOrder),
                        () -> closeable("kafka", closeOrder),
                        () -> {
                            failureStep.incrementAndGet();
                            throw new IllegalStateException("redis unavailable");
                        })));
        assertEquals(1, failureStep.get());
        assertEquals(List.of("kafka", "postgres"), closeOrder);
        assertTrue(failure.getCause() instanceof IllegalStateException);
    }

    private static AutoCloseable closeable(String name, List<String> closeOrder) {
        return () -> closeOrder.add(name);
    }
}
