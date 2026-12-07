package io.curiousfixes.testbranch.core;

import io.curiousfixes.testbranch.core.internal.DiagnosticEvidence;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.sql.SQLException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticEvidenceTest {
    @Test void optionalDiagnosticErrorCannotReplaceTheOriginalResourceException() {
        var original = new IllegalStateException("original provider failure");
        Map<String, String> hostile = new AbstractMap<>() {
            @Override public Set<Map.Entry<String, String>> entrySet() { throw new AssertionError("private diagnostic payload"); }
        };
        var thrown = assertThrows(IllegalStateException.class, () -> {
            try { throw original; }
            catch (IllegalStateException failure) {
                try { DiagnosticEvidence.write("metadata-control", failure, hostile, List.of()); }
                catch (Exception diagnostic) { failure.addSuppressed(diagnostic); }
                throw failure;
            }
        });
        assertSame(original, thrown); assertEquals(1, thrown.getSuppressed().length);
        assertInstanceOf(java.io.IOException.class, thrown.getSuppressed()[0]);
        assertFalse(thrown.getSuppressed()[0].getMessage().contains("private diagnostic payload"));
    }
    @Test void oversizedInfrastructureMetadataIsBoundedAndKnownSecretsAreRedacted() throws Exception {
        String secret = "private-metadata-secret";
        Path index = DiagnosticEvidence.write("metadata-control", new IllegalStateException("provider-original"),
                Map.of("operation", secret + "x".repeat(1000000)), List.of(secret));
        String text = Files.readString(index);
        assertTrue(text.contains("metadataTruncated=true")); assertFalse(text.contains(secret));
        assertTrue(Files.size(index) < 32768);
        var properties = new Properties(); try (var reader = Files.newBufferedReader(index)) { properties.load(reader); }
        assertTrue(properties.getProperty("operation").length() <= 1024);
        assertTrue(Files.size(index.getParent().resolve(properties.getProperty("exceptionFile"))) <= 98304);
    }
    @Test void providerPayloadUsesBoundedSnapshotAndNeverCallsPrintStackTrace() throws Exception {
        var failure = new IllegalStateException("provider-original") {
            @Override public void printStackTrace(java.io.PrintWriter writer) { throw new AssertionError("unsafe printer"); }
        };
        var second = new IllegalArgumentException("second");
        failure.initCause(second); second.initCause(failure);
        Path index = DiagnosticEvidence.write("core-negative-control", failure,
                Map.of("serverLogs", "password=private-value " + "x".repeat(1000000)), List.of());
        String payload = Files.readString(index.getParent().resolve("exception.log"));
        assertTrue(payload.contains("provider-original"));
        assertTrue(payload.contains("reference"));
        assertFalse(payload.contains("private-value"));
        assertTrue(payload.length() < 100000);
    }

    @Test void infrastructureIndexExcludesApplicationPayloadAndCredentials() throws Exception {
        var original = new SQLException("application-record-42 known-secret password=unlisted-secret", "08006");
        Path index = DiagnosticEvidence.write("core-negative-control", original, Map.of("operation", "test"), List.of("known-secret"));
        String metadata = Files.readString(index);
        assertFalse(metadata.contains("application-record-42"));
        assertFalse(metadata.contains("known-secret")); assertFalse(metadata.contains("unlisted-secret"));
        var properties = new Properties(); try (var input = Files.newBufferedReader(index)) { properties.load(input); }
        String payload = Files.readString(index.getParent().resolve(properties.getProperty("exceptionFile")));
        assertTrue(payload.contains("application-record-42")); assertTrue(payload.contains("SQLException"));
        assertTrue(payload.contains("SQLException: application-record-42"), "Preserve the provider exception text contract");
        assertFalse(payload.contains("known-secret")); assertFalse(payload.contains("unlisted-secret"));
        assertEquals("[08006]", properties.getProperty("sqlStates"));
        assertEquals(properties.getProperty("exceptionSha256"), HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    @Test void unapprovedMetadataFieldsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> DiagnosticEvidence.write("core-negative-control",
                new IllegalStateException("fixture"), Map.of("password", "fixture-secret"), List.of("fixture-secret")));
    }

    @Test void bothMetadataAndExceptionPayloadAreRestrictedToTheOwner() throws Exception {
        Path index = DiagnosticEvidence.write("core-negative-control", new IllegalStateException("fixture"), Map.of(), List.of());
        for (Path path : List.of(index, index.getParent().resolve("exception.log"))) {
            var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class);
            if (posix != null) assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), posix.readAttributes().permissions());
            else {
                var acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
                assertNotNull(acl, "Filesystem must enforce an owner-only ACL");
                var owner = Files.getOwner(path);
                assertTrue(acl.getAcl().stream().filter(entry -> entry.type() == AclEntryType.ALLOW)
                        .allMatch(entry -> entry.principal().equals(owner)));
            }
        }
    }
}
