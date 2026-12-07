package io.curiousfixes.testbranch.core.internal;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** A bounded owner-private provider journal. It never stores an original Throwable or deletes ownership files. */
final class ProviderDiagnosticStore {
    static final int MAX_CATEGORIES = 16, MAX_REPORT_BYTES = 131072, MAX_PAYLOAD_BYTES = 98304, MAX_INDEX_BYTES = 32768;
    // Per category: first/two latest slots. Include both fixed pending files even if failure prevents their removal.
    static final long MAX_STORAGE_BYTES = (long) MAX_CATEGORIES * 3 * 2 * MAX_REPORT_BYTES;
    @FunctionalInterface interface Sink { void write(Path path, String content) throws IOException; }
    record Data(String payload, Properties index) {
        Data { var copy = new Properties(); copy.putAll(index); index = copy; }
    }
    record Outcome(Path path, String state, String failureType) { }
    private final Path base;
    private final Sink sink;
    private final long completionMillis;
    private final Map<String, Category> categories = new LinkedHashMap<>();
    private final ArrayDeque<Task> queue = new ArrayDeque<>();
    private boolean running;
    private Task active;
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
        if (!outcome.state.equals("WRITTEN")) throw new IOException("Provider diagnostic " + outcome.state + "; handle=" + task.handle + "; causeType=" + outcome.failureType);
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
            catch (Throwable failure) { outcome = new Outcome(null, "FAILED", boundedType(failure)); }
            selected.result.complete(outcome);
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
        String index = index(properties);
        requireSize(task.data.payload, MAX_PAYLOAD_BYTES); requireSize(index, MAX_INDEX_BYTES);
        // Write into a slot other than the currently published latest pair. A partial write cannot corrupt that pair.
        sink.write(PrivateFiles.contained(directory, "exception.log"), task.data.payload);
        Path path = PrivateFiles.contained(directory, "failure.properties"); sink.write(path, index);
        if (slot != 0) category.lastSlot = slot;
        return path;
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
        return Map.of("categories", categories.size(), "retainedSnapshots", retained.size(),
                "queuedWrites", queue.size(), "activeWrites", active == null ? 0 : 1, "activeHandle", active == null ? "" : active.handle,
                "coalescedQueuedWrites", omitted, "maxStorageBytes", MAX_STORAGE_BYTES, "maxRetainedSnapshots", 33, "maxQueuedWrites", 32,
                "failedRetainedWrites", categories.values().stream().flatMap(c -> java.util.stream.Stream.of(c.first, c.latest)).filter(Objects::nonNull)
                        .filter(t -> t.result.isDone() && t.result.getNow(new Outcome(null, "PENDING", "")).state.equals("FAILED")).count());
    }
    synchronized boolean awaitIdle(java.time.Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (running) {
            long remaining = deadline - System.nanoTime(); if (remaining <= 0) return false;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        return true;
    }
    private static final class Category {
        final String name; long failures; Path directory; int lastSlot; Task first, latest;
        Category(String name) { this.name = name; }
    }
    private static final class Task {
        final Category category; final Data data; final long sequence;
        final String handle = UUID.randomUUID().toString(); final CompletableFuture<Outcome> result = new CompletableFuture<>();
        Task(Category category, Data data, long sequence) { this.category = category; this.data = data; this.sequence = sequence; }
    }
}
