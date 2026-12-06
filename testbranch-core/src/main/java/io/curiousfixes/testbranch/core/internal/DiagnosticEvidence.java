package io.curiousfixes.testbranch.core.internal;

import java.io.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/** Internal evidence storage; callers must supply only selected nonsecret infrastructure metadata. */
public final class DiagnosticEvidence {
    private static final Set<String> METADATA_FIELDS = Set.of("operation", "containerId", "imageId", "state", "startedAt",
            "publishedPorts", "issuedHost", "issuedPort", "expectedStartedAt", "localSocket", "remoteSocket", "channelId",
            "firstInboundByte", "observedAt", "SSLRequest.responseByte", "SSLRequest.observedAt", "GSSENCRequest.responseByte",
            "GSSENCRequest.observedAt", "fixtureServerPort", "fixtureClientSocket", "controlPort", "expectedRedisRunId",
            "actualRedisRunId", "expectedPostgresSystemId", "actualPostgresSystemId");
    private static final Set<String> PAYLOAD_FIELDS = Set.of("serverLogs", "firstInboundHex");
    public static <K, B> String formatBindings(Map<K, B[]> bindings, java.util.function.Function<B, String> format) {
        var selected = new TreeMap<String, List<String>>();
        bindings.forEach((key, values) -> selected.put(String.valueOf(key), values == null ? List.of()
                : Arrays.stream(values).map(format).toList()));
        return selected.toString();
    }
    public static Path write(String provider, Throwable cause, Map<String, String> metadata,
                             Collection<String> secrets) throws IOException {
        if (!provider.matches("[a-z-]{1,32}")) throw new IllegalArgumentException("Invalid diagnostic category.");
        var values = new Properties();
        for (var entry : metadata.entrySet()) {
            String key = entry.getKey().startsWith("initial.") ? entry.getKey().substring("initial.".length()) : entry.getKey();
            if (PAYLOAD_FIELDS.contains(key)) continue;
            if (!METADATA_FIELDS.contains(key)) throw new IllegalArgumentException("Unapproved diagnostic metadata field.");
            values.setProperty(entry.getKey(), entry.getValue());
        }
        values.setProperty("timestamp", Instant.now().toString());
        values.setProperty("provider", provider);
        Map<String, Object> snapshot = ThrowableSnapshot.capture(cause, secrets);
        StringBuilder stack = new StringBuilder(snapshot.toString());
        int payloads = 0;
        for (var entry : metadata.entrySet()) {
            String key = entry.getKey().startsWith("initial.") ? entry.getKey().substring("initial.".length()) : entry.getKey();
            if (PAYLOAD_FIELDS.contains(key) && payloads++ < 4) {
                // The temporary wrapper is never retained and limits/redacts provider logs too.
                var selected = ThrowableSnapshot.capture(new IllegalStateException(entry.getValue()), secrets);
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
        String payload = stack.toString();
        Path directory = PrivateFiles.runDirectory(Path.of(System.getProperty("user.home"), ".testbranch", "diagnostics", provider));
        // Keep arbitrary provider/application text out of the shareable infrastructure index.
        // Both files remain owner-private; the exception payload still requires review before sharing.
        Path exception = PrivateFiles.contained(directory, "exception.log");
        PrivateFiles.writeAtomic(exception, payload);
        values.setProperty("exceptionFile", "exception.log");
        try {
            values.setProperty("exceptionSha256", java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        StringWriter text = new StringWriter(); values.store(text, "Owner-private infrastructure index; exception payload stored separately");
        Path result = PrivateFiles.contained(directory, "failure.properties");
        PrivateFiles.writeAtomic(result, text.toString());
        return result;
    }

    public static String redact(String text, Collection<String> secrets) {
        for (String secret : secrets.stream().filter(Objects::nonNull).filter(s -> !s.isEmpty())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList()) text = text.replace(secret, "[REDACTED]");
        return text.replaceAll("(?i)(password|passwd|pwd|authorization|bearer|leaseToken)([\\s:=]+)[^\\s,;\\\"]+", "$1$2[REDACTED]");
    }
    private DiagnosticEvidence() { }
}
