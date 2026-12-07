package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticJournalTest {
    @TempDir Path directory;
    private static String id() { return UUID.randomUUID().toString(); }
    private static CompletableFuture<Void> record(DiagnosticJournal journal, DiagnosticJournal.History history, String id, String body) {
        history.begin(id, "java.io.IOException"); return journal.record(history, id, body);
    }

    @Test void tenThousandFailuresCoalesceWithFirstLatestAndNoThrowableQueue() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var writes = new AtomicInteger();
        var journal = new DiagnosticJournal(directory, (path, body) -> {
            entered.countDown();
            try { if (!release.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture gate timed out"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(e); }
            writes.incrementAndGet(); PrivateFiles.writeAtomic(path, body);
        }, body -> body);
        try {
            var history = new DiagnosticJournal.History(); String first = id();
            record(journal, history, first, "first"); assertTrue(entered.await(2, TimeUnit.SECONDS));
            String latest = null; CompletableFuture<Void> finalWrite = null;
            for (int i = 1; i < 10000; i++) {
                latest = id(); finalWrite = record(journal, history, latest, "latest-" + i);
            }
            assertEquals(2, journal.status().get("retainedRecords"));
            assertEquals(1, journal.status().get("activeCaptures"));
            assertTrue((long) journal.status().get("retainedReportUtf8Bytes") < 100);
            assertEquals(10000L, history.summary().get("failureCount"));
            assertEquals(9998L, history.summary().get("omittedFailures"));
            assertEquals(first, history.summary().get("firstCorrelationId"));
            assertEquals(latest, history.summary().get("latestCorrelationId"));
            release.countDown(); finalWrite.get(5, TimeUnit.SECONDS); journal.close();
            assertEquals("first", Files.readString(directory.resolve("failure-" + first + ".json")));
            assertEquals("latest-9999", Files.readString(directory.resolve("failure-" + latest + ".json")));
            try (var paths = Files.list(directory)) { assertEquals(2, paths.count()); }
            assertTrue(writes.get() <= 3, "Coalescing must not execute ten thousand queued writes");
            for (var field : DiagnosticJournal.History.class.getDeclaredFields())
                assertFalse(Throwable.class.isAssignableFrom(field.getType()));
        } finally { release.countDown(); journal.close(); }
    }

    @Test void runRecordAndByteLimitsDoNotTouchOwnershipFiles() throws Exception {
        Path ownership = Files.writeString(directory.resolve("lease-owned.json"), "unresolved immutable ownership");
        try (var journal = new DiagnosticJournal(directory, PrivateFiles::writeAtomic, body -> body)) {
            String body = "x".repeat(DiagnosticJournal.MAX_REPORT_BYTES);
            for (int i = 0; i < DiagnosticJournal.MAX_RECORDS; i++)
                record(journal, new DiagnosticJournal.History(), id(), body).get(5, TimeUnit.SECONDS);
            var rejected = new DiagnosticJournal.History();
            assertThrows(ExecutionException.class, () -> record(journal, rejected, id(), body).get());
            assertEquals(1L, rejected.summary().get("failureCount"));
            assertEquals(DiagnosticJournal.MAX_RECORDS, journal.status().get("retainedRecords"));
            assertTrue((long) journal.status().get("storedBytes") <= DiagnosticJournal.MAX_STORAGE_BYTES);
            assertEquals((long) DiagnosticJournal.MAX_RECORDS * DiagnosticJournal.MAX_REPORT_BYTES,
                    journal.status().get("retainedReportUtf8Bytes"));
            assertEquals("unresolved immutable ownership", Files.readString(ownership));
        }
    }

    @Test void partialSinkFailuresRetainExactPathsAndRemainBounded() throws Exception {
        var failing = new AtomicBoolean(true);
        try (var journal = new DiagnosticJournal(directory, (path, body) -> {
            PrivateFiles.writeAtomic(path, body);
            if (failing.get()) throw new java.io.IOException("Injected failure after partial success");
        }, body -> body)) {
            var history = new DiagnosticJournal.History();
            for (int i = 0; i < 20; i++)
                assertThrows(ExecutionException.class, () -> record(journal, history, id(), "body").get(5, TimeUnit.SECONDS));
            assertTrue((int) journal.status().get("trackedFiles") <= 3);
            try (var paths = Files.list(directory)) { assertTrue(paths.count() <= 3); }
            failing.set(false); record(journal, history, id(), "recovered").get(5, TimeUnit.SECONDS);
            assertEquals(0, journal.status().get("activeCaptures"));
            assertTrue((long) journal.status().get("failedCaptures") >= 20);
        }
    }

    @Test void blockedEnrichmentLeavesBaseEvidenceAndObservableWork() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var journal = new DiagnosticJournal(directory, PrivateFiles::writeAtomic, body -> {
            entered.countDown(); if (!release.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture timeout");
            throw new java.io.IOException("Docker unavailable");
        });
        try {
            var history = new DiagnosticJournal.History(); String correlation = id();
            var pending = record(journal, history, correlation, "original protected provider cause");
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertEquals("original protected provider cause", Files.readString(directory.resolve("failure-" + correlation + ".json")));
            assertFalse(pending.isDone()); assertEquals(1, journal.status().get("activeCaptures"));
            assertThrows(CoordinatorException.class, journal::close);
            assertEquals(1, journal.status().get("activeCaptures"), "Timeout must not pretend to cancel server work");
            release.countDown(); assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
        } finally { release.countDown(); journal.close(); }
    }

    @Test void lateSnapshotsCannotOverwriteLatestFailureAndInvalidRecordsAreRejected() throws Exception {
        try (var journal = new DiagnosticJournal(directory, PrivateFiles::writeAtomic, body -> body)) {
            var history = new DiagnosticJournal.History(); String first = id(), middle = id(), latest = id();
            history.begin(first, "First"); history.begin(middle, "Middle"); history.begin(latest, "Latest");
            journal.record(history, latest, "latest").get(5, TimeUnit.SECONDS);
            journal.record(history, first, "first").get(5, TimeUnit.SECONDS);
            assertThrows(ExecutionException.class, () -> journal.record(history, middle, "middle").get());
            assertEquals(latest, history.summary().get("latestCorrelationId"));
            assertThrows(IllegalArgumentException.class, () -> journal.record(history, "../ownership", "bad"));
            assertThrows(ExecutionException.class, () -> record(journal, history, id(), "x".repeat(DiagnosticJournal.MAX_REPORT_BYTES + 1)).get());
            assertEquals(2, journal.status().get("retainedRecords"));
        }
    }
}
