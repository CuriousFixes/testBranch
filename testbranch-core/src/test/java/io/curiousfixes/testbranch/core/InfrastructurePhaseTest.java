package io.curiousfixes.testbranch.core;

import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class InfrastructurePhaseTest {
    @TempDir Path directory;
    private Recording recording() {
        var recording = new Recording();
        recording.enable(InfrastructurePhase.EVENT_NAME).withThreshold(Duration.ZERO).withoutStackTrace();
        recording.setMaxSize(1024 * 1024); recording.start(); return recording;
    }
    @Test void opaqueTraceIdIsCanonicalDeterministicAndDoesNotEchoNonce() {
        String nonce = UUID.randomUUID().toString();
        String trace = InfrastructurePhase.requestTraceId(nonce);
        assertTrue(InfrastructurePhase.canonicalUuid(trace)); assertNotEquals(nonce, trace);
        assertEquals(trace, InfrastructurePhase.requestTraceId(nonce));
        assertEquals("", InfrastructurePhase.requestTraceId("password=private-value"));
    }
    @Test void nestedDurationsShareCorrelationWithoutMessagesOrPayloads() throws Exception {
        String trace = InfrastructurePhase.requestTraceId(UUID.randomUUID().toString());
        Path result = directory.resolve("phases.jfr");
        try (var recording = recording()) {
            int value = InfrastructurePhase.measure(trace, InfrastructurePhase.Phase.SERVER_POSTGRES, () ->
                    InfrastructurePhase.io(InfrastructurePhase.Phase.POSTGRES_INCARNATION_INSPECT, () -> 17));
            assertEquals(17, value);
            recording.stop(); recording.dump(result);
        }
        var events = RecordingFile.readAllEvents(result).stream().filter(e -> e.getEventType().getName().equals(InfrastructurePhase.EVENT_NAME) && trace.equals(e.getString("traceId"))).toList();
        assertEquals(2, events.size());
        assertTrue(events.stream().allMatch(e -> trace.equals(e.getString("traceId")) && e.getLong("processId") == ProcessHandle.current().pid()));
        assertTrue(events.stream().allMatch(e -> !e.getDuration().isNegative() && e.getString("outcome").equals("completed")));
        assertTrue(events.stream().allMatch(e -> e.getStackTrace() == null));
        assertTrue(events.getFirst().getEventType().getFields().stream().noneMatch(f -> f.getName().matches("message|requestId|endpoint|password|payload")));
    }
    @Test void providerFailureIsOriginalAndNeverRetainedAsAnEventPayload() throws Exception {
        Path result = directory.resolve("failure.jfr");
        var original = new IllegalStateException("PRIVATE-PROVIDER-APPLICATION-PAYLOAD");
        String trace = UUID.randomUUID().toString();
        try (var recording = recording()) {
            assertSame(original, assertThrows(IllegalStateException.class, () -> InfrastructurePhase.measure(
                    trace, InfrastructurePhase.Phase.SERVER_REDIS, () -> { throw original; })));
            recording.stop(); recording.dump(result);
        }
        var events = RecordingFile.readAllEvents(result).stream().filter(e -> e.getEventType().getName().equals(InfrastructurePhase.EVENT_NAME) && trace.equals(e.getString("traceId"))).toList();
        assertEquals(1, events.size()); assertEquals("failed", events.getFirst().getString("outcome"));
        assertEquals(IllegalStateException.class.getName(), events.getFirst().getString("exceptionType"));
        assertFalse(new String(Files.readAllBytes(result), java.nio.charset.StandardCharsets.ISO_8859_1).contains(original.getMessage()));
    }
    @Test void invalidDiagnosticMetadataCannotReplaceOrDuplicateTheResourceFailure() throws Exception {
        var calls = new AtomicInteger(); var original = new java.io.IOException("original resource exception");
        long failures = InfrastructurePhase.recordingFailures();
        try (var recording = recording()) {
            assertSame(original, assertThrows(java.io.IOException.class, () -> InfrastructurePhase.measure(
                    "credential-shaped-invalid-metadata", InfrastructurePhase.Phase.SERVER_POSTGRES,
                    () -> { calls.incrementAndGet(); throw original; })));
        }
        assertEquals(1, calls.get()); assertTrue(InfrastructurePhase.recordingFailures() > failures);
    }
}
