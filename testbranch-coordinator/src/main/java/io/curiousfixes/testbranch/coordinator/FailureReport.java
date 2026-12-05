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
        StringWriter stack = new StringWriter();
        failure.printStackTrace(new PrintWriter(stack));
        report.put("exception", redact(stack.toString(), secrets));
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
                StringWriter diagnostic = new StringWriter();
                inspectionFailure.printStackTrace(new PrintWriter(diagnostic));
                container.put("inspectionFailure", redact(diagnostic.toString(), secrets));
            }
            containers.add(container);
        }
        report.put("containers", containers);
        return report;
    }

    static String redact(String value, Collection<String> secrets) {
        // Longest first so overlapping credentials cannot leave a suffix behind.
        for (String secret : secrets.stream().filter(Objects::nonNull).filter(s -> !s.isEmpty())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList())
            value = value.replace(secret, "[REDACTED]");
        return value.replaceAll("(?i)(password|passwd|pwd|authorization|bearer|leaseToken)([\\s:=]+)[^\\s,;\\\"]+", "$1$2[REDACTED]");
    }
    private FailureReport() { }
}
