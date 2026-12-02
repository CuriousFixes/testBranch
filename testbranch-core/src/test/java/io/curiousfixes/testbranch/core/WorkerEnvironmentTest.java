package io.curiousfixes.testbranch.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerEnvironmentTest {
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
