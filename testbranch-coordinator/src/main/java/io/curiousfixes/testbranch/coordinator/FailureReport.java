package io.curiousfixes.testbranch.coordinator;

import java.time.Instant;
import java.util.*;

/** Exception payloads belong only in owner-private storage, never HTTP responses or normal logs. */
final class FailureReport {
    static Map<String, Object> capture(String correlation, String operation, Map<String, Object> ownership,
                                       Throwable failure, Collection<String> secrets) {
        return inspect(base(correlation, operation, ownership, failure, secrets), secrets);
    }

    static Map<String, Object> base(String correlation, String operation, Map<String, Object> ownership,
                                    Throwable failure, Collection<String> secrets) {
        var report = new LinkedHashMap<String, Object>();
        report.put("correlationId", correlation);
        report.put("timestamp", Instant.now().toString());
        report.put("operation", operation);
        report.put("ownership", ownership);
        report.put("causeTypesAndSqlStates", PostgreSqlCoordinator.failureSummary(failure));
        report.put("exception", serializeThrowable(failure, secrets));
        report.put("containers", List.of());
        return report;
    }

    static String enrich(String body) throws java.io.IOException {
        // Private bounded evidence has a different depth budget from untrusted HTTP input.
        var factory = com.fasterxml.jackson.core.JsonFactory.builder().streamReadConstraints(
                com.fasterxml.jackson.core.StreamReadConstraints.builder().maxNestingDepth(48).maxStringLength(8192).build()).build();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper(factory);
        @SuppressWarnings("unchecked") var report = (Map<String, Object>) mapper.readValue(body, Map.class);
        // Unexpected Docker errors cannot introduce arbitrary message strings without the original redaction context.
        return Protocol.encode(inspect(report, null));
    }

    private static Map<String, Object> inspect(Map<String, Object> report, Collection<String> secrets) {
        @SuppressWarnings("unchecked") var ownership = (Map<String, Object>) report.get("ownership");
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
        return io.curiousfixes.testbranch.core.internal.ThrowableSnapshot.capture(t, secrets);
    }

    static String redact(String value, Collection<String> secrets) {
        return io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.redact(value, secrets);
    }
    private FailureReport() { }
}
