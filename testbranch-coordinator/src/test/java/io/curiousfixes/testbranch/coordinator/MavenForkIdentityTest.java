package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenForkIdentityTest {
    @Test
    void independentJavaProcessesHaveDistinctPids() throws Exception {
        String java = ProcessHandle.current().info().command()
                .orElseThrow(() -> new IllegalStateException("Java executable unavailable."));
        String classpath = System.getProperty("java.class.path");

        Process first = new ProcessBuilder(List.of(java, "-cp", classpath,
                MavenForkWorkerMain.class.getName())).start();
        Process second = new ProcessBuilder(List.of(java, "-cp", classpath,
                MavenForkWorkerMain.class.getName())).start();

        String firstOutput = new String(first.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        String secondOutput = new String(second.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertTrue(first.waitFor(10, TimeUnit.SECONDS));
        assertTrue(second.waitFor(10, TimeUnit.SECONDS));

        assertTrue(firstOutput.startsWith("PID="));
        assertTrue(secondOutput.startsWith("PID="));
        assertTrue(!firstOutput.substring(4).equals(secondOutput.substring(4)));
    }
}
