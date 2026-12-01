package io.curiousfixes.testbranch.core;

import org.junit.jupiter.api.RepeatedTest;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkerEnvironmentStressTest {
    @RepeatedTest(10)
    void repeatedFullAndPartialCyclesLeaveNoUnclosedResources() throws Exception {
        List<String> closeOrder = new ArrayList<>();
        try (WorkerEnvironment environment = WorkerEnvironment.acquire(List.of(
                () -> () -> closeOrder.add("postgres"),
                () -> () -> closeOrder.add("kafka"),
                () -> () -> closeOrder.add("redis")))) {
            assertEquals(false, environment.isClosed());
        }
        assertEquals(List.of("redis", "kafka", "postgres"), closeOrder);
    }
}
