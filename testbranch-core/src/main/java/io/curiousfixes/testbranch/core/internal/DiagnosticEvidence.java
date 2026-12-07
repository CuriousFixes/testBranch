package io.curiousfixes.testbranch.core.internal;

import java.io.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/** Internal owner-private evidence. Per JVM, retain first/latest and an alternating backup for at most 16 categories.
 * One bounded capture and one tracked writer; the two-second completion grace is not an I/O cancellation deadline.
 * Prior JVM histories and failed fixed pending files require explicit review, never automatic name-based deletion.
 * Callers must supply only selected infrastructure metadata and still preserve their original resource exception.
 */
public final class DiagnosticEvidence {
    /** Optional collector must retain only a client and immutable configuration, never a manager, resource or Throwable. */
    @FunctionalInterface public interface Enricher { Map<String, String> collect(String containerId) throws Exception; }
    record Enrichment(Properties index, String logs) { }
    private static final java.util.concurrent.Semaphore CAPTURE = new java.util.concurrent.Semaphore(1);
    private static final java.util.concurrent.atomic.AtomicLong BUSY = new java.util.concurrent.atomic.AtomicLong();
    private static final ProviderDiagnosticStore STORE = new ProviderDiagnosticStore(
            Path.of(System.getProperty("user.home"), ".testbranch", "diagnostics"), ProviderDiagnosticStore::writeBoundedAtomic, 2000);
    private static final Set<String> METADATA_FIELDS = Set.of("operation", "containerId", "imageId", "state", "startedAt",
            "publishedPorts", "issuedHost", "issuedPort", "expectedStartedAt", "localSocket", "remoteSocket", "channelId",
            "firstInboundByte", "observedAt", "SSLRequest.responseByte", "SSLRequest.observedAt", "GSSENCRequest.responseByte",
            "GSSENCRequest.observedAt", "fixtureServerPort", "fixtureClientSocket", "controlPort", "expectedRedisRunId",
            "actualRedisRunId", "expectedPostgresSystemId", "actualPostgresSystemId", "metadataSource");
    private static final Set<String> PAYLOAD_FIELDS = Set.of("serverLogs", "firstInboundHex");
    public static <K, B> String formatBindings(Map<K, B[]> bindings, java.util.function.Function<B, String> format) {
        var selected = new TreeMap<String, List<String>>();
        bindings.forEach((key, values) -> selected.put(String.valueOf(key), values == null ? List.of()
                : Arrays.stream(values).map(format).toList()));
        return selected.toString();
    }
    public static Path write(String provider, Throwable cause, Map<String, String> metadata,
                             Collection<String> secrets) throws IOException {
        return write(provider, cause, metadata, secrets, null);
    }
    public static Path write(String provider, Throwable cause, Map<String, String> metadata,
                             Collection<String> secrets, Enricher enricher) throws IOException {
        if (!CAPTURE.tryAcquire()) {
            BUSY.updateAndGet(n -> n == Long.MAX_VALUE ? n : n + 1);
            throw new IOException("Provider diagnostic capture busy; original resource failure remains authoritative");
        }
        try { return captured(provider, cause, metadata, secrets, enricher); }
        catch (Error unavailable) {
            String type = unavailable.getClass().getName();
            throw new IOException("Provider diagnostic unavailable; causeType=" + type.substring(0, Math.min(256, type.length())));
        }
        finally { CAPTURE.release(); }
    }
    /** Explicit diagnostic state; pending I/O remains tracked and is not represented as cancelled. */
    public static Map<String, Object> status() {
        var result = new LinkedHashMap<String, Object>(STORE.status());
        result.put("busyCaptures", BUSY.get()); result.put("activeCaptures", 1 - CAPTURE.availablePermits()); return Map.copyOf(result);
    }
    private static Path captured(String provider, Throwable cause, Map<String, String> metadata,
                             Collection<String> secrets, Enricher enricher) throws IOException {
        if (!provider.matches("[a-z-]{1,32}")) throw new IllegalArgumentException("Invalid diagnostic category.");
        List<String> context = boundedSecrets(secrets);
        var values = new Properties();
        int fields = 0, remaining = 8192;
        for (var entry : metadata.entrySet()) {
            if (++fields > 64) throw new IllegalArgumentException("Provider metadata field limit exceeded");
            String key = entry.getKey().startsWith("initial.") ? entry.getKey().substring("initial.".length()) : entry.getKey();
            if (PAYLOAD_FIELDS.contains(key)) continue;
            if (!METADATA_FIELDS.contains(key)) throw new IllegalArgumentException("Unapproved diagnostic metadata field.");
            String original = entry.getValue();
            String selected = context == null ? "[OMITTED]" : original == null ? "[UNAVAILABLE]"
                    : redact(original.substring(0, Math.min(original.length(), 5120)), context);
            int retained = Math.min(remaining, Math.min(1024, selected.length()));
            if (retained < selected.length() || original != null && original.length() > 1024) values.setProperty("metadataTruncated", "true");
            values.setProperty(entry.getKey(), selected.substring(0, retained)); remaining -= retained;
        }
        values.setProperty("timestamp", Instant.now().toString());
        values.setProperty("provider", provider);
        Map<String, Object> snapshot = ThrowableSnapshot.capture(cause, context);
        StringBuilder stack = new StringBuilder(snapshot.toString());
        int payloads = 0;
        for (var entry : metadata.entrySet()) {
            String key = entry.getKey().startsWith("initial.") ? entry.getKey().substring("initial.".length()) : entry.getKey();
            if (PAYLOAD_FIELDS.contains(key) && payloads++ < 4) {
                // The temporary wrapper is never retained and limits/redacts provider logs too.
                var selected = ThrowableSnapshot.capture(new IllegalStateException(entry.getValue()), context);
                stack.append("\n").append(entry.getKey()).append("\n").append(selected.get("message"));
            }
        }
        var states = new ArrayList<String>();
        var pending = new ArrayDeque<Map<?, ?>>(); pending.add(snapshot);
        while (!pending.isEmpty()) {
            var next = pending.removeFirst();
            if (next.get("type") instanceof String type) {
                stack.append("\n").append(type);
                if (next.get("message") instanceof String message) stack.append(": ").append(message);
            }
            if (next.get("sqlState") instanceof String state) states.add(state);
            if (next.get("cause") instanceof Map<?, ?> nested) pending.add(nested);
            if (next.get("suppressed") instanceof List<?> children)
                for (Object child : children) if (child instanceof Map<?, ?> nested) pending.add(nested);
        }
        values.setProperty("sqlStates", states.toString());
        String payload = boundedPayload(stack.toString());
        // Keep arbitrary provider/application text out of the shareable infrastructure index.
        // Both files remain owner-private; the exception payload still requires review before sharing.
        values.setProperty("exceptionFile", "exception.log");
        values.setProperty("exceptionSha256", sha256(payload));
        return STORE.write(provider, new ProviderDiagnosticStore.Data(payload, values, enricher));
    }

    static String sha256(String value) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static Enrichment enrichment(Map<String, String> metadata) throws IOException {
        var values = new Properties(); String logs = null; int fields = 0, remaining = 4096;
        for (var entry : metadata.entrySet()) {
            if (++fields > 32) throw new IOException("Optional provider metadata field limit exceeded");
            String key = entry.getKey(), value = entry.getValue();
            if (value == null) value = "[UNAVAILABLE]";
            if (key.equals("serverLogs")) {
                String selected = redact(value.substring(0, Math.min(value.length(), 16384)), List.of());
                byte[] bytes = selected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                logs = bytes.length <= MAX_OPTIONAL_LOG_BYTES ? selected : new String(bytes, 0, MAX_OPTIONAL_LOG_BYTES - 128, java.nio.charset.StandardCharsets.UTF_8) + "\n[TRUNCATED]\n";
            } else {
                if (!METADATA_FIELDS.contains(key)) throw new IOException("Unapproved optional provider metadata field");
                String selected = redact(value.substring(0, Math.min(value.length(), 1024)), List.of());
                int retained = Math.min(remaining, selected.length()); remaining -= retained;
                values.setProperty("enriched." + key, selected.substring(0, retained));
            }
        }
        return new Enrichment(values, logs);
    }
    private static final int MAX_OPTIONAL_LOG_BYTES = ProviderDiagnosticStore.MAX_LOG_BYTES - 256;

    private static List<String> boundedSecrets(Collection<String> secrets) {
        if (secrets == null) return null;
        var selected = new ArrayList<String>(); int count = 0;
        for (String value : secrets) {
            if (++count > ThrowableSnapshot.MAX_SECRETS || value != null && value.length() > 4096) return null;
            if (value != null && !value.isEmpty()) selected.add(value);
        }
        return selected;
    }
    private static String boundedPayload(String value) {
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length <= ProviderDiagnosticStore.MAX_PAYLOAD_BYTES) return value;
        return new String(bytes, 0, ProviderDiagnosticStore.MAX_PAYLOAD_BYTES - 128, java.nio.charset.StandardCharsets.UTF_8)
                + "\n[TRUNCATED: provider report byte limit]\n";
    }

    public static String redact(String text, Collection<String> secrets) {
        for (String secret : secrets.stream().filter(Objects::nonNull).filter(s -> !s.isEmpty())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList()) text = text.replace(secret, "[REDACTED]");
        return text.replaceAll("(?i)(password|passwd|pwd|authorization|bearer|leaseToken)([\\s:=]+)[^\\s,;\\\"]+", "$1$2[REDACTED]");
    }
    private DiagnosticEvidence() { }
}
