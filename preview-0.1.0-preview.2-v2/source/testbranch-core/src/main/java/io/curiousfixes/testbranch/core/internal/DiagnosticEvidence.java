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
        StringWriter stack = new StringWriter(); cause.printStackTrace(new PrintWriter(stack));
        metadata.forEach((key, value) -> {
            if (PAYLOAD_FIELDS.contains(key.startsWith("initial.") ? key.substring("initial.".length()) : key))
                stack.append("\n").append(key).append("\n").append(value);
        });
        String payload = redact(stack.toString(), secrets);
        var states = new ArrayList<String>();
        var pending = new ArrayDeque<Throwable>(); pending.add(cause);
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        while (!pending.isEmpty() && seen.size() < 32) {
            var next = pending.removeFirst(); if (!seen.add(next)) continue;
            if (next instanceof java.sql.SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().matches("[A-Z0-9]{5}")) states.add(sql.getSQLState());
            if (next.getCause() != null) pending.add(next.getCause());
            for (Throwable suppressed : next.getSuppressed()) if (pending.size() < 32) pending.add(suppressed);
        }
        values.setProperty("sqlStates", states.toString());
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
