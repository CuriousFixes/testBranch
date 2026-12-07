package io.curiousfixes.testbranch.core.internal;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** A bounded owner-private provider journal. It never stores an original Throwable or deletes ownership files. */
final class ProviderDiagnosticStore {
    static final int MAX_CATEGORIES = 16, MAX_REPORT_BYTES = 147456, MAX_PAYLOAD_BYTES = 98304, MAX_INDEX_BYTES = 32768, MAX_LOG_BYTES = 16384;
    // Per category: first/two latest slots. Include both fixed pending files even if failure prevents their removal.
    static final long MAX_STORAGE_BYTES = (long) MAX_CATEGORIES * 3 * 2 * MAX_REPORT_BYTES;
    @FunctionalInterface interface Sink { void write(Path path, String content) throws IOException; }
    record Data(String payload, Properties index, DiagnosticEvidence.Enricher enricher) {
        Data(String payload, Properties index) { this(payload, index, null); }
        Data { var copy = new Properties(); copy.putAll(index); index = copy; }
    }
    record Outcome(Path path, String state, String failureType, String failureDetails) {
        Outcome(Path path, String state, String failureType) { this(path, state, failureType, ""); }
    }
    private final Path base;
    private final Sink sink;
    private final long completionMillis;
    private final Map<String, Category> categories = new LinkedHashMap<>();
    private final ArrayDeque<Task> queue = new ArrayDeque<>();
    private boolean running;
    private Task active;
    private final ArrayDeque<Task> enrichmentQueue = new ArrayDeque<>();
    private boolean enriching;
    private Task activeEnrichment;
    private long omittedEnrichments, failedEnrichments;
    private long omitted;

    ProviderDiagnosticStore(Path base, Sink sink, long completionMillis) {
        this.base = base.toAbsolutePath().normalize(); this.sink = sink; this.completionMillis = completionMillis;
    }
    Path write(String provider, Data data) throws IOException {
        if (provider == null || !provider.matches("[a-z-]{1,32}")) throw new IllegalArgumentException("Invalid provider diagnostic category");
        requireSize(data.payload, MAX_PAYLOAD_BYTES); requireSize(index(data.index), MAX_INDEX_BYTES - 2048);
        Task task;
        synchronized (this) {
            Category category = categories.get(provider);
            if (category == null) {
                if (categories.size() >= MAX_CATEGORIES) throw new IOException("Provider diagnostic category capacity exhausted; original resource failure remains authoritative");
                category = new Category(provider); categories.put(provider, category);
            }
            if (category.failures != Long.MAX_VALUE) category.failures++;
            task = new Task(category, data, category.failures);
            if (category.first == null) category.first = task;
            else {
                Task previous = category.latest;
                if (previous != null && queue.remove(previous)) {
                    previous.result.complete(new Outcome(null, "OMITTED", "")); if (omitted != Long.MAX_VALUE) omitted++;
                }
                category.latest = task;
            }
            if (queue.size() >= 2 * MAX_CATEGORIES) {
                task.result.complete(new Outcome(null, "FAILED", "queue_capacity"));
                throw new IOException("Provider diagnostic queue capacity exhausted");
            }
            queue.addLast(task);
            if (!running) {
                running = true;
                var writer = new Thread(this::drain, "testbranch-provider-diagnostics"); writer.setDaemon(true);
                try { writer.start(); }
                catch (Throwable unavailable) {
                    running = false; queue.remove(task);
                    task.result.complete(new Outcome(null, "FAILED", boundedType(unavailable)));
                }
            }
        }
        Outcome outcome;
        try { outcome = task.result.get(completionMillis, TimeUnit.MILLISECONDS); }
        catch (TimeoutException pending) { throw new IOException("Provider diagnostic PENDING; handle=" + task.handle + "; writer remains tracked"); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new IOException("Provider diagnostic wait interrupted; handle=" + task.handle + "; writer remains tracked");
        } catch (ExecutionException impossible) { throw new IOException("Provider diagnostic completion unavailable; handle=" + task.handle); }
        if (!outcome.state.equals("WRITTEN")) throw new IOException("Provider diagnostic " + outcome.state + "; handle=" + task.handle + "; causeType=" + outcome.failureType + "; protectedDetails=" + outcome.failureDetails);
        return outcome.path;
    }
    private void drain() {
        while (true) {
            Task selected;
            synchronized (this) {
                selected = queue.pollFirst();
                if (selected == null) { active = null; running = false; notifyAll(); return; }
                active = selected;
            }
            Outcome outcome;
            try { outcome = new Outcome(persist(selected), "WRITTEN", ""); }
            catch (Throwable failure) {
                String details;
                try { details = ThrowableSnapshot.capture(failure, List.of()).toString(); }
                catch (Throwable unavailable) { details = "[UNAVAILABLE]"; }
                outcome = new Outcome(null, "FAILED", boundedType(failure), details.substring(0, Math.min(details.length(), 2048)));
            }
            selected.result.complete(outcome);
            if (outcome.path != null && selected.data.enricher != null) scheduleEnrichment(selected);
            synchronized (this) { active = null; notifyAll(); }
        }
    }
    private Path persist(Task task) throws IOException {
        Category category = task.category;
        if (category.directory == null) category.directory = PrivateFiles.runDirectory(base.resolve(category.name));
        int slot = task == category.first ? 0 : category.lastSlot == 1 ? 2 : 1;
        Path directory = category.directory.resolve(switch (slot) { case 0 -> "first"; case 1 -> "latest-a"; default -> "latest-b"; });
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectory(directory); PrivateFiles.restrict(directory, true);
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Diagnostic slot is not a private directory");
        var properties = new Properties(); properties.putAll(task.data.index);
        properties.setProperty("diagnosticHandle", task.handle);
        properties.setProperty("failureCount", Long.toString(task.sequence));
        properties.setProperty("omittedFailureCount", Long.toString(Math.max(0, task.sequence - 2)));
        properties.setProperty("retention", "first/latest; one alternating backup; per-JVM category cap 16");
        if (task.data.enricher != null) properties.setProperty("enrichmentState", "PENDING");
        String index = index(properties);
        requireSize(task.data.payload, MAX_PAYLOAD_BYTES); requireSize(index, MAX_INDEX_BYTES);
        // Write into a slot other than the currently published latest pair. A partial write cannot corrupt that pair.
        Path path = PrivateFiles.contained(directory, "failure.properties");
        Slot selected = category.slots[slot];
        synchronized (selected) {
            selected.handle = null; // A partial replacement must also invalidate any older optional result.
            sink.write(PrivateFiles.contained(directory, "exception.log"), task.data.payload);
            sink.write(path, index);
            selected.handle = task.handle; task.slot = selected; task.path = path; task.publishedIndex = properties;
        }
        if (slot != 0) category.lastSlot = slot;
        return path;
    }
    private synchronized void scheduleEnrichment(Task task) {
        // First is immutable; replace only queued latest enrichment for the same category.
        if (task != task.category.first) {
            enrichmentQueue.removeIf(previous -> {
                if (previous.category == task.category && previous != previous.category.first) {
                    previous.enrichmentState = "OMITTED"; omittedEnrichments++; return true;
                }
                return false;
            });
        }
        if (enrichmentQueue.size() >= 2 * MAX_CATEGORIES) {
            task.enrichmentState = "OMITTED"; omittedEnrichments++; return;
        }
        task.enrichmentState = "PENDING"; enrichmentQueue.addLast(task);
        if (!enriching) {
            enriching = true;
            var collector = new Thread(this::enrich, "testbranch-provider-diagnostic-enrichment"); collector.setDaemon(true);
            try { collector.start(); }
            catch (Throwable unavailable) {
                enriching = false;
                while (!enrichmentQueue.isEmpty()) {
                    Task failed = enrichmentQueue.removeFirst(); failed.enrichmentState = "FAILED";
                    failed.enrichmentFailureType = boundedType(unavailable); failedEnrichments++;
                }
            }
        }
    }
    private void enrich() {
        while (true) {
            Task task;
            synchronized (this) {
                task = enrichmentQueue.pollFirst();
                if (task == null) { activeEnrichment = null; enriching = false; notifyAll(); return; }
                activeEnrichment = task;
            }
            var properties = new Properties(); properties.putAll(task.publishedIndex);
            String logs = null;
            try {
                var result = DiagnosticEvidence.enrichment(task.data.enricher.collect(task.data.index.getProperty("containerId")));
                properties.putAll(result.index()); logs = result.logs(); properties.setProperty("enrichmentState", "COMPLETE");
            } catch (Throwable unavailable) {
                task.enrichmentFailureType = boundedType(unavailable);
                properties.setProperty("enrichmentState", "FAILED"); properties.setProperty("enrichmentFailureType", boundedType(unavailable));
            }
            properties.setProperty("enrichmentObservedAt", java.time.Instant.now().toString());
            try {
                synchronized (task.slot) {
                    if (!task.handle.equals(task.slot.handle)) { task.enrichmentState = "OMITTED"; synchronized (this) { omittedEnrichments++; } }
                    else {
                        if (logs != null) {
                            String content = "diagnosticHandle=" + task.handle + "\n" + logs;
                            requireSize(content, MAX_LOG_BYTES);
                            sink.write(PrivateFiles.contained(task.path.getParent(), "server.log"), content);
                            properties.setProperty("serverLogsFile", "server.log");
                            properties.setProperty("serverLogsSha256", DiagnosticEvidence.sha256(content));
                        }
                        String index = index(properties); requireSize(index, MAX_INDEX_BYTES);
                        sink.write(task.path, index); task.enrichmentState = properties.getProperty("enrichmentState");
                    }
                }
            } catch (Throwable unavailable) { task.enrichmentState = "FAILED"; task.enrichmentFailureType = boundedType(unavailable); }
            synchronized (this) {
                if (task.enrichmentState.equals("FAILED")) failedEnrichments++;
                activeEnrichment = null; notifyAll();
            }
        }
    }
    static String index(Properties properties) throws IOException {
        var text = new java.io.StringWriter(); properties.store(text, "Owner-private bounded provider evidence"); return text.toString();
    }
    static void requireSize(String text, int limit) throws IOException {
        if (text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > limit) throw new IOException("Provider diagnostic serialized-size limit exceeded");
    }
    static void writeBoundedAtomic(Path target, String content) throws IOException {
        Path parent = target.getParent(); PrivateFiles.contained(parent, target.getFileName().toString());
        Path pending = PrivateFiles.contained(parent, "." + target.getFileName() + ".pending");
        // CREATE_NEW refuses a leftover pending file. No new random temporary names accumulate on repeated I/O failure.
        // Preserve that exact failed write for explicit review rather than deleting a file based on its name.
        if (Files.getFileStore(parent).supportsFileAttributeView(java.nio.file.attribute.PosixFileAttributeView.class))
            Files.createFile(pending, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
        else Files.createFile(pending);
        PrivateFiles.restrict(pending, false);
        Files.writeString(pending, content, java.nio.charset.StandardCharsets.UTF_8);
        try { Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException unsupported) { Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING); }
    }
    private static String boundedType(Throwable failure) {
        String type = failure.getClass().getName(); return type.substring(0, Math.min(type.length(), 256));
    }
    synchronized Map<String, Object> status() {
        var retained = Collections.newSetFromMap(new IdentityHashMap<Task, Boolean>());
        for (Category category : categories.values()) { retained.add(category.first); if (category.latest != null) retained.add(category.latest); }
        if (active != null) retained.add(active);
        retained.addAll(enrichmentQueue); if (activeEnrichment != null) retained.add(activeEnrichment);
        return Map.ofEntries(Map.entry("categories", categories.size()), Map.entry("retainedSnapshots", retained.size()),
                Map.entry("queuedWrites", queue.size()), Map.entry("activeWrites", active == null ? 0 : 1), Map.entry("activeHandle", active == null ? "" : active.handle),
                Map.entry("coalescedQueuedWrites", omitted), Map.entry("maxStorageBytes", MAX_STORAGE_BYTES), Map.entry("maxRetainedSnapshots", 66), Map.entry("maxQueuedWrites", 32),
                Map.entry("queuedEnrichments", enrichmentQueue.size()), Map.entry("activeEnrichments", activeEnrichment == null ? 0 : 1),
                Map.entry("activeEnrichmentHandle", activeEnrichment == null ? "" : activeEnrichment.handle),
                Map.entry("omittedEnrichments", omittedEnrichments), Map.entry("failedEnrichments", failedEnrichments),
                Map.entry("retainedEnrichmentStates", categories.values().stream().flatMap(c -> java.util.stream.Stream.of(c.first, c.latest))
                        .filter(Objects::nonNull).filter(t -> t.data.enricher != null)
                        .map(t -> Map.of("handle", t.handle, "state", t.enrichmentState, "failureType", t.enrichmentFailureType)).toList()),
                Map.entry("failedRetainedWrites", categories.values().stream().flatMap(c -> java.util.stream.Stream.of(c.first, c.latest)).filter(Objects::nonNull)
                        .filter(t -> t.result.isDone() && t.result.getNow(new Outcome(null, "PENDING", "")).state.equals("FAILED")).count()));
    }
    synchronized boolean awaitIdle(java.time.Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (running || enriching) {
            long remaining = deadline - System.nanoTime(); if (remaining <= 0) return false;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        return true;
    }
    private static final class Category {
        final String name; long failures; Path directory; int lastSlot; Task first, latest;
        final Slot[] slots = {new Slot(), new Slot(), new Slot()};
        Category(String name) { this.name = name; }
    }
    private static final class Slot { String handle; }
    private static final class Task {
        final Category category; final Data data; final long sequence;
        final String handle = UUID.randomUUID().toString(); final CompletableFuture<Outcome> result = new CompletableFuture<>();
        Slot slot; Path path; Properties publishedIndex; volatile String enrichmentState = "NONE", enrichmentFailureType = "";
        Task(Category category, Data data, long sequence) { this.category = category; this.data = data; this.sequence = sequence; }
    }
}
