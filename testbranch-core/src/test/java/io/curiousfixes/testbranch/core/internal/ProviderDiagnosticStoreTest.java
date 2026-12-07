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
