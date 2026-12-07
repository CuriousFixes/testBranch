package io.curiousfixes.testbranch.coordinator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Coalescing owner-private diagnostic storage. It never contains provider handles or Throwables.
 * Only this instance's recorded diagnostic paths can be replaced/deleted. Ownership files are never touched.
 */
final class DiagnosticJournal implements AutoCloseable {
    static final int MAX_RECORDS = 128, MAX_REPORT_BYTES = 131072;
    static final long MAX_STORAGE_BYTES = 18L * 1024 * 1024;
    private final Path directory;
    private final Sink sink;
    private final Enricher enricher;
    private final List<Slot> slots = new ArrayList<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), task -> {
                Thread thread = new Thread(task, "testbranch-diagnostics"); thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private final Map<Path, Integer> files = new LinkedHashMap<>();
    private boolean draining, closed;
    private long storedBytes, omitted, failedWrites;
    private int active;

    DiagnosticJournal(Path directory, Sink sink, Enricher enricher) {
        this.directory = directory; this.sink = sink; this.enricher = enricher;
    }

    static final class History {
        private long failures;
        private String firstCorrelation, latestCorrelation, firstType, latestType;
        private Slot first, latest;
        synchronized void begin(String correlation, String type) {
            failures++;
            if (firstCorrelation == null) { firstCorrelation = correlation; firstType = type.substring(0, Math.min(256, type.length())); }
            latestCorrelation = correlation; latestType = type.substring(0, Math.min(256, type.length()));
        }
        synchronized Map<String, Object> summary() {
            if (failures == 0) return Map.of();
            var result = new LinkedHashMap<String, Object>();
            result.put("failureCount", failures); result.put("firstCorrelationId", firstCorrelation);
            result.put("latestCorrelationId", latestCorrelation);
            result.put("firstFailureType", firstType); result.put("latestFailureType", latestType);
            result.put("omittedFailures", Math.max(0, failures - Math.min(2, failures)));
            return result;
        }
    }

    /** Caller supplies an already bounded/redacted immutable string; no Throwable crosses the executor boundary. */
    synchronized CompletableFuture<Void> record(History history, String correlation, String body) {
        var completion = new CompletableFuture<Void>();
        if (correlation == null || !correlation.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw new IllegalArgumentException("Invalid diagnostic correlation.");
        if (closed || body.getBytes(StandardCharsets.UTF_8).length > MAX_REPORT_BYTES) {
            omitted++; completion.completeExceptionally(new IOException("Diagnostic record unavailable or oversized.")); return completion;
        }
        Slot selected;
        synchronized (history) {
            boolean isFirst = correlation.equals(history.firstCorrelation);
            if (!isFirst && !correlation.equals(history.latestCorrelation)) {
                omitted++; completion.completeExceptionally(new IOException("Diagnostic superseded before capture.")); return completion;
            }
            selected = isFirst ? history.first : history.latest;
            if (selected == null || (!isFirst && selected == history.first)) {
                if (slots.size() >= MAX_RECORDS) { omitted++; completion.completeExceptionally(new IOException("Diagnostic run capacity exhausted.")); return completion; }
                selected = new Slot(); slots.add(selected);
                if (isFirst) { history.first = selected; if (correlation.equals(history.latestCorrelation)) history.latest = selected; }
                else history.latest = selected;
            }
        }
        // A superseded caller receives explicit coalescing; there is no per-failure queue or captured closure.
        if (selected.completion != null && !selected.completion.isDone())
            selected.completion.completeExceptionally(new IOException("Diagnostic superseded by a later failure."));
        selected.correlation = correlation; selected.body = body; selected.bodyBytes = body.getBytes(StandardCharsets.UTF_8).length; selected.version++;
        selected.completion = completion; selected.status = "PENDING";
        if (!draining) {
            draining = true;
            try { executor.execute(this::drain); }
            catch (RejectedExecutionException stopped) {
                draining = false; selected.status = "EXECUTOR_UNAVAILABLE";
                completion.completeExceptionally(new IOException("Diagnostic executor unavailable."));
            }
        }
        return completion;
    }

    private void drain() {
        while (true) {
            Slot selected = null; String correlation = null, body = null; long version = 0;
            CompletableFuture<Void> completion = null;
            synchronized (this) {
                for (Slot slot : slots) if (slot.version != slot.attempted) {
                    selected = slot; version = slot.version; slot.attempted = version;
                    correlation = slot.correlation; body = slot.body; completion = slot.completion;
                    slot.status = "WRITING"; active = 1; break;
                }
                if (selected == null) { active = 0; draining = false; return; }
            }
            try {
                persist(selected, correlation, body);
                // Optional Docker enrichment is outside both journal and coordinator lifecycle monitors.
                String enriched = enricher.enrich(body);
                if (!enriched.equals(body)) persist(selected, correlation, enriched);
                synchronized (this) { if (selected.version == version) selected.status = "STORED"; active = 0; }
                completion.complete(null);
            } catch (Throwable diagnosticFailure) {
                synchronized (this) {
                    failedWrites++; active = 0;
                    if (selected.version == version) selected.status = "CAPTURE_FAILED";
                }
                // No arbitrary diagnostic exception graph is retained in futures.
                completion.completeExceptionally(new IOException("Protected diagnostic capture failed; ownership unchanged."));
            } finally { synchronized (this) { active = 0; } }
        }
    }

    private void persist(Slot slot, String correlation, String body) throws IOException {
        int bytes = body.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_REPORT_BYTES) throw new IOException("Diagnostic report size exceeded.");
        Path target = PrivateFiles.contained(directory, "failure-" + correlation + ".json");
        if (slot.pendingDelete != null) { deleteOwned(slot.pendingDelete); slot.pendingDelete = null; }
        if (slot.incompletePath != null && !slot.incompletePath.equals(target)) {
            deleteOwned(slot.incompletePath); slot.incompletePath = null;
        }
        Path previous = slot.storedPath;
        synchronized (this) {
            int old = files.getOrDefault(target, 0), reserved = Math.max(bytes, old);
            // Include the atomic writer's temporary file in the byte/file bounds.
            if (storedBytes + reserved - old + bytes > MAX_STORAGE_BYTES
                    || (!files.containsKey(target) && files.size() >= MAX_RECORDS + 1))
                throw new IOException("Diagnostic storage quota exhausted.");
            files.put(target, reserved); storedBytes += reserved - old;
            slot.incompletePath = target; // Retain exact ownership even if a sink writes partially then throws.
        }
        sink.write(target, body);
        synchronized (this) {
            storedBytes += bytes - files.get(target); files.put(target, bytes);
            slot.storedPath = target; slot.incompletePath = null;
            if (previous != null && !previous.equals(target)) slot.pendingDelete = previous;
        }
        if (slot.pendingDelete != null) { deleteOwned(slot.pendingDelete); slot.pendingDelete = null; }
    }

    private void deleteOwned(Path path) throws IOException {
        synchronized (this) { if (!files.containsKey(path)) throw new IOException("Unregistered diagnostic file."); }
        Files.deleteIfExists(path);
        synchronized (this) { storedBytes -= files.remove(path); }
    }

    synchronized Map<String, Object> status() {
        return Map.of("retainedRecords", slots.size(), "retainedReportUtf8Bytes", slots.stream().mapToLong(s -> s.bodyBytes).sum(),
                "storedBytes", storedBytes, "trackedFiles", files.size(), "activeCaptures", active, "omittedCaptures", omitted, "failedCaptures", failedWrites,
                "pendingRecords", slots.stream().filter(s -> !s.status.equals("STORED")).count(), "closed", closed);
    }

    @Override public void close() {
        synchronized (this) { closed = true; executor.shutdown(); }
        try {
            if (!executor.awaitTermination(2, TimeUnit.SECONDS))
                throw new CoordinatorException("Diagnostic capture remains active; bounded records retained for inspection.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new CoordinatorException("Interrupted while waiting for tracked diagnostics.", interrupted);
        }
    }

    private static final class Slot {
        String correlation, body, status = "PENDING";
        long version, attempted;
        int bodyBytes;
        Path storedPath, pendingDelete, incompletePath;
        CompletableFuture<Void> completion;
    }
    @FunctionalInterface interface Sink { void write(Path path, String body) throws IOException; }
    @FunctionalInterface interface Enricher { String enrich(String body) throws Exception; }
}
