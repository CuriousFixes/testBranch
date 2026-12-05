package io.curiousfixes.testbranch.core.internal;

import java.io.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/** Internal evidence storage; callers must supply only selected nonsecret infrastructure metadata. */
public final class DiagnosticEvidence {
    public static Path write(String provider, Throwable cause, Map<String, String> metadata,
                             Collection<String> secrets) throws IOException {
        if (!provider.matches("[a-z-]{1,32}")) throw new IllegalArgumentException("Invalid diagnostic category.");
        var values = new Properties();
        values.putAll(metadata);
        values.setProperty("timestamp", Instant.now().toString());
        values.setProperty("provider", provider);
        StringWriter stack = new StringWriter(); cause.printStackTrace(new PrintWriter(stack));
        values.setProperty("originalException", stack.toString());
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
        for (String key : values.stringPropertyNames()) values.setProperty(key, redact(values.getProperty(key), secrets));
        StringWriter text = new StringWriter(); values.store(text, "Owner-private provider failure; review application data before sharing");
        Path directory = PrivateFiles.runDirectory(Path.of(System.getProperty("user.home"), ".testbranch", "diagnostics", provider));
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
