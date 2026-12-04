package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class FailureDiagnosticsTest {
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
