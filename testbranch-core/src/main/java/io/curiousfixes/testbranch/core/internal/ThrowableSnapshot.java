package io.curiousfixes.testbranch.core.internal;

import java.sql.SQLException;
import java.util.*;

/** Bounded owner-private evidence. Messages are never suitable for public export.
 * Limits bound retained output and traversal, not JVM allocation inside final JDK accessors.
 * This performs no I/O and does not promise a wall-clock deadline for JVM monitor acquisition.
 */
public final class ThrowableSnapshot {
    public static final int MAX_DEPTH = 8, MAX_NODES = 32, MAX_FRAMES = 128;
    public static final int MAX_MESSAGE = 1024, MAX_FIELD = 256, MAX_TEXT = 16384, MAX_SUPPRESSED = 8;
    public static final int MAX_SECRETS = 8193; // Coordinator: one token plus two credentials for each of 4096 requests.
    private final IdentityHashMap<Throwable, Integer> seen = new IdentityHashMap<>();
    private final Set<Throwable> active = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<String> secrets = new ArrayList<>();
    private int frames, text;
    private boolean redactionUnavailable;

    private ThrowableSnapshot(Collection<String> supplied) {
        if (supplied == null) { redactionUnavailable = true; return; }
        int count = 0;
        for (String secret : supplied) {
            if (++count > MAX_SECRETS || (secret != null && secret.length() > 4096)) {
                redactionUnavailable = true; secrets.clear(); return;
            }
            if (secret != null && !secret.isEmpty()) secrets.add(secret);
        }
        secrets.sort(Comparator.comparingInt(String::length).reversed());
    }

    public static Map<String, Object> capture(Throwable failure, Collection<String> secrets) {
        try { return new ThrowableSnapshot(secrets).node(failure, 0); }
        catch (Throwable unavailable) {
            // Never invoke toString/getMessage on either failure while handling diagnostic failure.
            return Map.of("unavailable", "snapshot", "type", failure == null ? "java.lang.Throwable"
                    : failure.getClass().getName().substring(0, Math.min(MAX_FIELD, failure.getClass().getName().length())));
        }
    }

    private Map<String, Object> node(Throwable failure, int depth) {
        if (failure == null) return Map.of();
        if (redactionUnavailable) return Map.of("unavailableRedaction", true,
                "unavailable", List.of("redactionContext"));
        Integer previous = seen.get(failure);
        if (previous != null) return Map.of("reference", previous, "cycle", active.contains(failure));
        if (depth >= MAX_DEPTH || seen.size() >= MAX_NODES) return Map.of("truncated", "traversal");
        if (text > MAX_TEXT - MAX_FIELD) return Map.of("truncated", "text");
        var result = new LinkedHashMap<String, Object>();
        int id = seen.size() + 1; seen.put(failure, id); active.add(failure);
        result.put("id", id);
        result.put("type", field(failure.getClass().getName(), MAX_FIELD, result));
        var unavailable = new ArrayList<String>();
        if (standard(failure, "getMessage", Throwable.class)) {
            try { result.put("message", field(failure.getMessage(), MAX_MESSAGE, result)); }
            catch (Throwable ignored) { unavailable.add("message"); }
        } else unavailable.add("message");
        var stack = new ArrayList<Map<String, Object>>();
        if (standard(failure, "getStackTrace", Throwable.class)) {
            try {
                var elements = failure.getStackTrace();
                int available = Math.min(elements.length, MAX_FRAMES - frames);
                for (int i = 0; i < available; i++) {
                    if (text > MAX_TEXT - 3 * MAX_FIELD) {
                        result.put("truncatedFrames", elements.length - i); break;
                    }
                    StackTraceElement frame = elements[i];
                    frames++;
                    if (frame == null || frame.getClassName().length() > MAX_FIELD
                            || frame.getMethodName().length() > MAX_FIELD
                            || (frame.getFileName() != null && frame.getFileName().length() > MAX_FIELD)) continue;
                    var entry = new LinkedHashMap<String, Object>();
                    entry.put("class", field(frame.getClassName(), MAX_FIELD, result));
                    entry.put("method", field(frame.getMethodName(), MAX_FIELD, result));
                    entry.put("file", field(frame.getFileName(), MAX_FIELD, result));
                    entry.put("line", frame.getLineNumber()); entry.put("native", frame.isNativeMethod());
                    stack.add(entry);
                }
                if (stack.size() < elements.length) result.put("truncatedFrames", elements.length - stack.size());
            } catch (Throwable ignored) { unavailable.add("stackFrames"); }
        } else unavailable.add("stackFrames");
        result.put("stackFrames", stack);
        if (standard(failure, "getCause", Throwable.class)) {
            try { Throwable cause = failure.getCause(); if (cause != null) result.put("cause", node(cause, depth + 1)); }
            catch (Throwable ignored) { unavailable.add("cause"); }
        } else unavailable.add("cause");
        try {
            var suppressed = failure.getSuppressed(); // final JDK method; returned array is not retained.
            var selected = new ArrayList<Map<String, Object>>();
            for (int i = 0; i < Math.min(suppressed.length, MAX_SUPPRESSED); i++) selected.add(node(suppressed[i], depth + 1));
            if (!selected.isEmpty()) result.put("suppressed", selected);
            if (suppressed.length > MAX_SUPPRESSED) result.put("truncatedSuppressed", suppressed.length - MAX_SUPPRESSED);
        } catch (Throwable ignored) { unavailable.add("suppressed"); }
        if (failure instanceof SQLException sql) {
            if (standard(sql, "getSQLState", SQLException.class)) {
                try { String state = sql.getSQLState();
                    if (state != null && state.matches("[A-Z0-9]{5}")) result.put("sqlState", state);
                } catch (Throwable ignored) { unavailable.add("sqlState"); }
            } else unavailable.add("sqlState");
            if (standard(sql, "getErrorCode", SQLException.class)) {
                try { result.put("vendorCode", sql.getErrorCode()); }
                catch (Throwable ignored) { unavailable.add("vendorCode"); }
            } else unavailable.add("vendorCode");
        }
        if (!unavailable.isEmpty()) result.put("unavailable", unavailable);
        active.remove(failure);
        return result;
    }

    private static boolean standard(Throwable value, String method, Class<?> owner) {
        try {
            Class<?> declaring = value.getClass().getMethod(method).getDeclaringClass();
            // Exact JDK-owned filesystem exceptions have a standard composed message. User subclasses
            // remain excluded because their overridden callbacks need not be safe.
            return declaring == owner || (method.equals("getMessage")
                    && value.getClass().getModule() == Object.class.getModule()
                    && declaring.getModule() == Object.class.getModule());
        }
        catch (ReflectiveOperationException | SecurityException denied) { return false; }
    }

    private String field(String value, int limit, Map<String, Object> node) {
        if (value == null) return null;
        if (redactionUnavailable) { node.put("unavailableRedaction", true); return "[OMITTED]"; }
        // Look beyond the retained prefix so a secret crossing the boundary is redacted in full.
        String prefix = value.substring(0, Math.min(value.length(), limit + 4096));
        String redacted = DiagnosticEvidence.redact(prefix, secrets);
        int retained = Math.min(Math.min(limit, redacted.length()), MAX_TEXT - text);
        if (value.length() > limit || redacted.length() > retained) node.put("truncatedText", true);
        text += retained;
        return redacted.substring(0, retained);
    }

    private ThrowableSnapshot() { throw new AssertionError(); }
}
