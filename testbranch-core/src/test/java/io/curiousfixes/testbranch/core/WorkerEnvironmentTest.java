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
