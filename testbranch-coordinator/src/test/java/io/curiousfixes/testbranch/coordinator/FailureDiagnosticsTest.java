package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Collection;
import static org.junit.jupiter.api.Assertions.*;

class FailureDiagnosticsTest {
    @Test void emitsStructuredFixtureForIndependentExporterContract() throws Exception {
        var failure = new SQLException("PRIVATE-FIXTURE-SENTINEL " + "m".repeat(10000), "08006", 17);
        var frames = new StackTraceElement[128];
        java.util.Arrays.fill(frames, new StackTraceElement("Example" + "x".repeat(180),
                "method" + "y".repeat(180), "Source" + "z".repeat(180) + ".java", 42));
        frames[0] = new StackTraceElement("Oversized" + "x".repeat(2000), "method", "x".repeat(2000) + ".java", 1);
        failure.setStackTrace(frames);
        var cause = new IllegalStateException("nested"); failure.initCause(cause); cause.initCause(failure);
        failure.addSuppressed(cause);
        var report = FailureReport.capture("17465389-6dab-47b5-9f6e-ad37ce3ec711", "release",
                Map.of("state", "CLEANUP_PENDING"), failure, List.of("PRIVATE-FIXTURE-SENTINEL"));
        String fixtureId = "a".repeat(64);
        report.put("ownership", Map.of("state", "CLEANUP_PENDING", "postgresContainerId", fixtureId));
        report.put("containers", List.of(Map.of("ownedId", fixtureId,
                "inspectionFailure", serializeThrowable(new java.io.IOException("PRIVATE-FIXTURE-SENTINEL"), null))));
        String encoded = Protocol.encode(report);
        assertTrue(encoded.length() < 100000);
        assertFalse(encoded.contains("PRIVATE-FIXTURE-SENTINEL"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/structured-diagnostic-fixture.json"), encoded);
    }

    @Test void sharedNodesAreReferencesRatherThanFalseCycles() {
        var shared = new SQLException("private", "08006", -17);
        var root = new IllegalStateException("root", shared); root.addSuppressed(shared);
        var report = serializeThrowable(root, List.of());
        var cause = (Map<?, ?>) report.get("cause");
        var reference = (Map<?, ?>) ((List<?>) report.get("suppressed")).getFirst();
        assertEquals(cause.get("id"), reference.get("reference"));
        assertEquals(false, reference.get("cycle"));
        assertEquals(-17, cause.get("vendorCode"));
    }

    @Test void unexpectedSqlAndSecretCollectionBehaviorProducesExplicitUnavailableEvidence() {
        var sql = new SQLException("original") {
            @Override public String getSQLState() { throw new AssertionError("SQL accessor"); }
            @Override public int getErrorCode() { throw new AssertionError("vendor accessor"); }
        };
        var report = serializeThrowable(sql, List.of());
        assertFalse(report.containsKey("sqlState")); assertFalse(report.containsKey("vendorCode"));
        assertTrue(((List<?>) report.get("unavailable")).containsAll(List.of("sqlState", "vendorCode")));
        var failingSecrets = new java.util.AbstractCollection<String>() {
            public int size() { return 1; }
            public java.util.Iterator<String> iterator() { throw new AssertionError("collection failure"); }
        };
        assertEquals("snapshot", serializeThrowable(sql, failingSecrets).get("unavailable"));
    }

    @Test void boundedRedactionDoesNotExposeSecretsCrossingTruncationBoundary() {
        String secret = "CAPABILITY-" + "s".repeat(3000);
        var failure = new IllegalStateException("x".repeat(1000) + secret + "tail");
        var report = serializeThrowable(failure, List.of(secret));
        assertFalse(report.toString().contains("CAPABILITY"));
        assertTrue(report.toString().contains("[REDACTED]"));
        assertTrue(((String) report.get("message")).length() <= 1024);
        var omitted = serializeThrowable(failure, List.of("s".repeat(4097)));
        assertEquals(true, omitted.get("unavailableRedaction"));
        assertFalse(omitted.containsKey("message"));
        assertFalse(omitted.containsKey("type"));
        assertEquals(omitted, serializeThrowable(failure, null));
        var manySecrets = new java.util.ArrayList<String>();
        for (int i = 0; i < 256; i++) manySecrets.add("unused-capability-" + i);
        manySecrets.add(secret);
        var many = serializeThrowable(failure, manySecrets);
        assertFalse(many.toString().contains("CAPABILITY"));
        assertFalse(many.containsKey("unavailableRedaction"));
        assertTrue(((String) many.get("message")).contains("[REDACTED]"));
    }

    @Test void serializerBoundsCyclesAndRepeatedSharedNodes() {
        var first = new IllegalStateException("first");
        var second = new IllegalStateException("second");
        first.initCause(second); second.initCause(first); first.addSuppressed(second);
        var report = serializeThrowable(first, List.of());
        assertTrue(report.toString().contains("reference"));
        assertTrue(report.toString().length() < 100000);
    }

    @Test void serializerBoundsDeepWideAndOversizedFailures() {
        Throwable root = new IllegalStateException("root");
        for (int i = 0; i < 1000; i++) root = new IllegalStateException("nested", root);
        for (int i = 0; i < 1000; i++) root.addSuppressed(new IllegalStateException("x".repeat(10000)));
        var report = serializeThrowable(root, List.of());
        assertTrue(report.toString().contains("truncated"));
        assertTrue(report.toString().length() < 100000);
    }

    @Test void serializerDoesNotInvokeUnexpectedThrowableAccessors() {
        var failure = new IllegalStateException("original") {
            @Override public String getMessage() { throw new AssertionError("message accessor"); }
            @Override public synchronized Throwable getCause() { throw new AssertionError("cause accessor"); }
            @Override public StackTraceElement[] getStackTrace() { throw new AssertionError("stack accessor"); }
        };
        var report = serializeThrowable(failure, List.of());
        assertDoesNotThrow(() -> PostgreSqlCoordinator.failureSummary(failure));
        assertTrue(report.toString().contains("unavailable"));
        assertTrue(report.toString().contains("FailureDiagnosticsTest"));
    }

    @Test void serializerRejectsMalformedSqlStateAndBoundsFrames() {
        var failure = new SQLException("sensitive credential", "08006\nSECRET");
        var frames = new StackTraceElement[10000];
        java.util.Arrays.fill(frames, new StackTraceElement("Example", "method", "Example.java", 1));
        failure.setStackTrace(frames);
        var report = serializeThrowable(failure, List.of("credential"));
        assertFalse(report.containsKey("sqlState"));
        assertTrue(((List<?>) report.get("stackFrames")).size() <= 128);
        assertFalse(report.toString().contains("credential"));
        assertTrue(report.toString().contains("truncated"));
    }

    private static Map<String, Object> serializeThrowable(Throwable t, Collection<String> secrets) {
        try {
            Method m = FailureReport.class.getDeclaredMethod("serializeThrowable", Throwable.class, Collection.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            var result = (Map<String, Object>) m.invoke(null, t, secrets);
            return result;
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new AssertionError("Reflection failed", e);
        }
    }

    @Test void protectedReportPreservesCauseAndSuppressedStacksButRedactsCredentials() {
        var cause = new SQLException("lost connection password=unknown-secret; capability-secret", "08006");
        var root = new IllegalStateException("provider failed", cause);
        root.addSuppressed(new java.io.IOException("manifest failure bearer secret-token"));
        var report = FailureReport.capture("correlation", "release", java.util.Map.of(), root,
                java.util.List.of("capability-secret", "secret-token"));
        String evidence = report.toString();
        assertTrue(evidence.contains("provider failed"));
        assertTrue(evidence.contains("manifest failure"));
        assertTrue(evidence.contains("SQLException"));
        assertTrue(evidence.contains("FailureDiagnosticsTest"));
        for (String secret : new String[]{"unknown-secret", "capability-secret", "secret-token"})
            assertFalse(evidence.contains(secret));
    }

    @Test void diagnosticsPreserveTypesAndSqlStatesWithoutCredentialBearingMessages() {
        var sql = new SQLException("PASSWORD=private-value; bearer=private-capability; SQL contains secrets", "08006");
        var root = new IllegalStateException("sensitive path /private/secret", sql);
        root.addSuppressed(new SQLException("another private password", "08006\nFORGED_SECRET"));
        String summary = PostgreSqlCoordinator.failureSummary(root);
        assertTrue(summary.contains("java.lang.IllegalStateException"));
        assertTrue(summary.contains("java.sql.SQLException[SQLSTATE=08006]"));
        for (String secret : new String[]{"private-value", "private-capability", "/private/secret", "FORGED_SECRET", "password"})
            assertFalse(summary.contains(secret));
    }

    @Test void cyclicSuppressedAndCauseGraphsAreBounded() {
        var first = new IllegalStateException("secret-one"); var second = new IllegalArgumentException("secret-two");
        first.initCause(second); second.initCause(first);
        first.addSuppressed(second); second.addSuppressed(first);
        String summary = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> PostgreSqlCoordinator.failureSummary(first));
        assertTrue(summary.contains("IllegalStateException")); assertTrue(summary.contains("IllegalArgumentException"));
        assertTrue(summary.length() < 4096); assertFalse(summary.contains("secret"));
    }

    @Test void structuredExceptionSerializationPreservesStackFramesAndSqlState() {
        var sql = new SQLException("connection failed", "08001");
        var root = new IllegalStateException("acquisition failed", sql);
        root.addSuppressed(new java.io.IOException("cleanup failed"));
        var exception = serializeThrowable(root, java.util.List.of());
        assertEquals("java.lang.IllegalStateException", exception.get("type"));
        assertEquals("acquisition failed", exception.get("message"));
        assertTrue(((List<?>) exception.get("stackFrames")).size() > 0);
        var cause = (Map<String, Object>) exception.get("cause");
        assertNotNull(cause);
        assertEquals("java.sql.SQLException", cause.get("type"));
        assertEquals("08001", cause.get("sqlState"));
        assertEquals(0, cause.get("vendorCode")); // SQLException default error code
        var suppressed = (List<?>) exception.get("suppressed");
        assertEquals(1, suppressed.size());
        assertEquals("java.io.IOException", ((Map<String, Object>) suppressed.get(0)).get("type"));
    }

    @Test void structuredExceptionSerializationHandlesDeepCauseChain() {
        var level3 = new SQLException("root cause", "08006");
        var level2 = new IllegalArgumentException("level 2", level3);
        var level1 = new IllegalStateException("level 1", level2);
        var exception = serializeThrowable(level1, java.util.List.of());
        var cause1 = (Map<String, Object>) exception.get("cause");
        assertNotNull(cause1);
        var cause2 = (Map<String, Object>) cause1.get("cause");
        assertNotNull(cause2);
        assertEquals("java.sql.SQLException", cause2.get("type"));
        assertEquals("08006", cause2.get("sqlState"));
        assertNull(cause2.get("cause"));
    }

    @Test void structuredExceptionSerializationHandlesMultilineMessages() {
        var multiline = new IllegalStateException("line1\nline2\rline3\r\nline4");
        var exception = serializeThrowable(multiline, java.util.List.of());
        String msg = (String) exception.get("message");
        assertTrue(msg.contains("line1"));
        assertTrue(msg.contains("line2"));
        assertTrue(msg.contains("line3"));
        assertTrue(msg.contains("line4"));
    }

    @Test void structuredExceptionSerializationRedactsSecretsInMessage() {
        var withSecret = new IllegalStateException("password=secret123; token=abc");
        var exception = serializeThrowable(withSecret, java.util.List.of("secret123", "abc"));
        String msg = (String) exception.get("message");
        assertFalse(msg.contains("secret123"));
        assertFalse(msg.contains("abc"));
        assertTrue(msg.contains("[REDACTED]"));
    }

    @Test void structuredExceptionSerializationHandlesNullMessage() {
        var nullMsg = new IllegalStateException((String) null);
        var exception = serializeThrowable(nullMsg, java.util.List.of());
        assertNull(exception.get("message"));
    }

    @Test void structuredExceptionSerializationHandlesEmptySuppressed() {
        var simple = new IllegalStateException("simple");
        var exception = serializeThrowable(simple, java.util.List.of());
        assertFalse(exception.containsKey("suppressed"));
    }

    @Test void structuredExceptionSerializationHandlesNullCause() {
        var simple = new IllegalStateException("simple");
        var exception = serializeThrowable(simple, java.util.List.of());
        assertFalse(exception.containsKey("cause"));
    }
}
