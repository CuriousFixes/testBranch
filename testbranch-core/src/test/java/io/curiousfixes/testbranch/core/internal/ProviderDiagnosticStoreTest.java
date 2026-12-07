package io.curiousfixes.testbranch.core.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ProviderDiagnosticStoreTest {
    @TempDir Path directory;
    private ProviderDiagnosticStore.Data data(String value) {
        var properties = new Properties(); properties.setProperty("exceptionFile", "exception.log");
        return new ProviderDiagnosticStore.Data(value, properties);
    }
    @Test void blockedOptionalEnrichmentCannotBlockBaseEvidenceOrUnrelatedWrites() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var store = new ProviderDiagnosticStore(directory, ProviderDiagnosticStore::writeBoundedAtomic, 1000);
        var original = data("original provider cause");
        try {
            Path first = store.write("fixture", new ProviderDiagnosticStore.Data(original.payload(), original.index(), id -> {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("Fixture latch expired");
                return Map.of("state", "running", "serverLogs", "password=private-value optional tail");
            }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals("original provider cause", Files.readString(first.getParent().resolve("exception.log")));
            assertTrue(Files.readString(first).contains("enrichmentState=PENDING"));
            Path unrelated = store.write("unrelated", data("independent failure"));
            assertEquals("independent failure", Files.readString(unrelated.getParent().resolve("exception.log")));
            assertEquals(1, store.status().get("activeEnrichments"));
            assertFalse(store.awaitIdle(Duration.ZERO));
        } finally { release.countDown(); assertTrue(store.awaitIdle(Duration.ofSeconds(5))); }
        try (var paths = Files.walk(directory)) {
            Path log = paths.filter(p -> p.getFileName().toString().equals("server.log")).findFirst().orElseThrow();
            assertTrue(Files.readString(log).contains("optional tail")); assertFalse(Files.readString(log).contains("private-value"));
        }
    }
    @Test void failedEnrichmentIndexWritePreservesTheOriginalPublishedPairAndOwnership() throws Exception {
        var reject = new java.util.concurrent.atomic.AtomicBoolean(false);
        var store = new ProviderDiagnosticStore(directory, (path, value) -> {
            if (reject.get() && path.getFileName().toString().equals("failure.properties")) throw new IOException("Injected enrichment index failure");
            ProviderDiagnosticStore.writeBoundedAtomic(path, value);
        }, 1000);
        Path ownership = Files.writeString(directory.resolve("owner.json"), "unresolved owner");
        var original = data("original cause");
        Path first = store.write("fixture", new ProviderDiagnosticStore.Data(original.payload(), original.index(), id -> {
            reject.set(true); return Map.of("serverLogs", "optional tail");
        }));
        assertTrue(store.awaitIdle(Duration.ofSeconds(5)));
        assertEquals("original cause", Files.readString(first.getParent().resolve("exception.log")));
        assertTrue(Files.readString(first).contains("enrichmentState=PENDING"));
        assertEquals(1L, store.status().get("failedEnrichments")); assertEquals("unresolved owner", Files.readString(ownership));
    }
    @Test void staleEnrichmentCannotOverwriteAReusedLatestSlotAndQueueRemainsBounded() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var store = new ProviderDiagnosticStore(directory, ProviderDiagnosticStore::writeBoundedAtomic, 1000);
        store.write("fixture", data("immutable first"));
        var original = data("stale latest");
        try {
            store.write("fixture", new ProviderDiagnosticStore.Data(original.payload(), original.index(), id -> {
                entered.countDown(); if (!release.await(15, TimeUnit.SECONDS)) throw new IOException("Fixture latch expired");
                return Map.of("state", "stale optional result");
            }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Path latest = null;
            for (int i = 0; i < 100; i++) {
                var next = data("latest-" + i);
                latest = store.write("fixture", new ProviderDiagnosticStore.Data(next.payload(), next.index(), id -> Map.of("state", "fresh optional result")));
            }
            assertTrue((int) store.status().get("queuedEnrichments") <= 1);
            assertTrue((int) store.status().get("retainedSnapshots") <= 66);
            release.countDown(); assertTrue(store.awaitIdle(Duration.ofSeconds(5)));
            assertEquals("latest-99", Files.readString(latest.getParent().resolve("exception.log")));
            assertFalse(Files.readString(latest).contains("stale optional result"));
            assertTrue(Files.readString(latest).contains("fresh optional result"));
        } finally { release.countDown(); assertTrue(store.awaitIdle(Duration.ofSeconds(5))); }
    }
    @Test void blockedWriterIsTrackedAndTenThousandLatestCapturesCoalesce() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var store = new ProviderDiagnosticStore(directory, (path, value) -> {
            entered.countDown();
            try { if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("Fixture latch expired"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
            ProviderDiagnosticStore.writeBoundedAtomic(path, value);
        }, 0);
        try {
            assertThrows(IOException.class, () -> store.write("fixture", data("first")));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 10000; i++) {
                String payload = "latest-" + i;
                assertThrows(IOException.class, () -> store.write("fixture", data(payload)));
            }
            var status = store.status();
            assertEquals(2, status.get("retainedSnapshots")); assertEquals(1, status.get("activeWrites")); assertEquals(1, status.get("queuedWrites"));
            assertEquals(9999L, status.get("coalescedQueuedWrites"));
        } finally { release.countDown(); assertTrue(store.awaitIdle(Duration.ofSeconds(5))); }
        var files = new ArrayList<Path>(); try (var paths = Files.walk(directory)) { paths.filter(Files::isRegularFile).forEach(files::add); }
        assertEquals(4, files.size());
        assertTrue(files.stream().anyMatch(path -> { try { return Files.readString(path).equals("latest-9999"); } catch (IOException e) { throw new AssertionError(e); } }));
    }
    @Test void partialLatestWritePreservesThePreviouslyPublishedPair() throws Exception {
        Path ownership = Files.writeString(directory.resolve("owner.json"), "unresolved ownership sentinel");
        var reject = new java.util.concurrent.atomic.AtomicBoolean(false);
        var store = new ProviderDiagnosticStore(directory, (path, value) -> {
            if (reject.get() && path.getFileName().toString().equals("failure.properties")) throw new IOException("Injected index failure");
            ProviderDiagnosticStore.writeBoundedAtomic(path, value);
        }, 1000);
        Path first = store.write("fixture", data("original")); Path latest = store.write("fixture", data("published-latest"));
        byte[] index = Files.readAllBytes(latest); reject.set(true);
        assertThrows(IOException.class, () -> store.write("fixture", data("partial-new-latest")));
        assertArrayEquals(index, Files.readAllBytes(latest));
        assertEquals("published-latest", Files.readString(latest.getParent().resolve("exception.log")));
        assertEquals("original", Files.readString(first.getParent().resolve("exception.log")));
        reject.set(false); Path recovered = store.write("fixture", data("new-latest"));
        assertEquals("new-latest", Files.readString(recovered.getParent().resolve("exception.log")));
        assertEquals("unresolved ownership sentinel", Files.readString(ownership));
        assertTrue(store.awaitIdle(Duration.ofSeconds(5)));
    }
    @Test void fixedPendingFileIsPreservedAndRepeatedFailureCannotCreateMoreTemps() throws Exception {
        var store = new ProviderDiagnosticStore(directory, ProviderDiagnosticStore::writeBoundedAtomic, 1000);
        Path first = store.write("fixture", data("first"));
        Path latestDirectory = first.getParent().getParent().resolve("latest-a"); Files.createDirectory(latestDirectory);
        Path pending = Files.writeString(latestDirectory.resolve(".failure.properties.pending"), "unresolved exact fixture write");
        for (int i = 0; i < 1000; i++) assertThrows(IOException.class, () -> store.write("fixture", data("latest")));
        assertEquals("unresolved exact fixture write", Files.readString(pending));
        try (var paths = Files.walk(directory)) { assertEquals(4, paths.filter(Files::isRegularFile).count()); }
        assertEquals("first", Files.readString(first.getParent().resolve("exception.log")));
        assertTrue(store.awaitIdle(Duration.ofSeconds(5)));
    }
    @Test void categoryAndReportLimitsFailBeforeNewStorageIsCreated() throws Exception {
        var store = new ProviderDiagnosticStore(directory, ProviderDiagnosticStore::writeBoundedAtomic, 1000);
        assertThrows(IOException.class, () -> store.write("large", data("x".repeat(ProviderDiagnosticStore.MAX_PAYLOAD_BYTES + 1))));
        assertEquals(0, store.status().get("categories"));
        for (char category = 'a'; category <= 'p'; category++) store.write("fixture-" + category, data("bounded"));
        assertThrows(IOException.class, () -> store.write("fixture-q", data("refused")));
        assertEquals(16, store.status().get("categories"));
        try (var paths = Files.walk(directory)) { assertEquals(32, paths.filter(Files::isRegularFile).count()); }
        assertTrue(store.awaitIdle(Duration.ofSeconds(5)));
    }
}
