package io.curiousfixes.testbranch.coordinator;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.*;

/** Exception payloads belong only in owner-private storage, never HTTP responses or normal logs. */
final class FailureReport {
    static Map<String, Object> capture(String correlation, String operation, Map<String, Object> ownership,
                                       Throwable failure, Collection<String> secrets) {
        var report = new LinkedHashMap<String, Object>();
        report.put("correlationId", correlation);
        report.put("timestamp", Instant.now().toString());
        report.put("operation", operation);
        report.put("ownership", ownership);
        report.put("causeTypesAndSqlStates", PostgreSqlCoordinator.failureSummary(failure));
        report.put("exception", serializeThrowable(failure, secrets));
        var containers = new ArrayList<Map<String, Object>>();
        for (var entry : ownership.entrySet()) {
            if (!entry.getKey().endsWith("ContainerId") || !(entry.getValue() instanceof String id)) continue;
            var container = new LinkedHashMap<String, Object>();
            container.put("ownedId", id);
            try {
                var inspected = org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                container.put("inspectedId", inspected.getId());
                container.put("imageId", inspected.getImageId());
                var state = inspected.getState();
                container.put("status", state.getStatus());
                container.put("startedAt", state.getStartedAt());
                container.put("finishedAt", state.getFinishedAt());
                container.put("exitCode", state.getExitCodeLong());
                var ports = new LinkedHashMap<String, Object>();
                if (inspected.getNetworkSettings() != null && inspected.getNetworkSettings().getPorts() != null) {
                    inspected.getNetworkSettings().getPorts().getBindings().forEach((port, bindings) ->
                            ports.put(port.toString(), bindings == null ? List.of() : Arrays.stream(bindings)
                                    .map(binding -> Map.of("hostIp", Objects.toString(binding.getHostIp(), ""),
                                            "hostPort", Objects.toString(binding.getHostPortSpec(), ""))).toList()));
                }
                container.put("publishedPorts", ports);
            } catch (RuntimeException inspectionFailure) {
                container.put("inspectionFailure", serializeThrowable(inspectionFailure, secrets));
            }
            containers.add(container);
        }
        report.put("containers", containers);
        return report;
    }

    static Map<String, Object> serializeThrowable(Throwable t, Collection<String> secrets) {
        var result = new LinkedHashMap<String, Object>();
        if (t == null) return result;
        result.put("type", t.getClass().getName());
        var msg = t.getMessage();
        result.put("message", msg != null ? redact(msg, secrets) : null);
        var frames = new ArrayList<Map<String, Object>>();
        for (StackTraceElement frame : t.getStackTrace()) {
            var f = new LinkedHashMap<String, Object>();
            f.put("class", frame.getClassName());
            f.put("method", frame.getMethodName());
            f.put("file", frame.getFileName());
            f.put("line", frame.getLineNumber());
            f.put("native", frame.isNativeMethod());
            frames.add(f);
        }
        result.put("stackFrames", frames);
        if (t.getCause() != null) {
            result.put("cause", serializeThrowable(t.getCause(), secrets));
        }
        if (t.getSuppressed().length > 0) {
            var suppressed = new ArrayList<Map<String, Object>>();
            for (Throwable s : t.getSuppressed()) {
                suppressed.add(serializeThrowable(s, secrets));
            }
            result.put("suppressed", suppressed);
        }
        if (t instanceof java.sql.SQLException sql) {
            String state = sql.getSQLState();
            if (state != null && state.matches("[A-Z0-9]{5}")) {
                result.put("sqlState", state);
            }
            result.put("vendorCode", sql.getErrorCode());
        }
        return result;
    }

    static String redact(String value, Collection<String> secrets) {
        return io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.redact(value, secrets);
    }
    private FailureReport() { }
}
