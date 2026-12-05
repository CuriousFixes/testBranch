package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class FailureDiagnosticsTest {
    @Test void protectedReportPreservesCauseAndSuppressedStacksButRedactsCredentials() {
        var cause = new SQLException("lost connection password=unknown-secret; capability-secret", "08006");
        var root = new IllegalStateException("provider failed", cause);
        root.addSuppressed(new java.io.IOException("manifest failure bearer secret-token"));
        var report = FailureReport.capture("correlation", "release", java.util.Map.of(), root,
                java.util.List.of("capability-secret", "secret-token"));
        String evidence = report.toString();
        assertTrue(evidence.contains("provider failed"));
        assertTrue(evidence.contains("manifest failure"));
        assertTrue(evidence.contains("SQLException[SQLSTATE=08006]"));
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
}
