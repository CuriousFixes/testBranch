package io.curiousfixes.testbranch.redis;

import io.curiousfixes.testbranch.core.internal.DiagnosticEvidence;
import io.curiousfixes.testbranch.core.internal.HostPorts;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.wait.strategy.HttpWaitStrategy;
import org.testcontainers.utility.DockerImageName;
import java.util.*;

/** Qualification sidecar: host-aware ports and evidence before Testcontainers removes a failed startup. */
final class OwnedToxiproxy extends ToxiproxyContainer {
    OwnedToxiproxy(DockerImageName image) {
        super(image);
        withCreateContainerCmdModifier(command -> HostPorts.withAvailableRange(command.getExposedPorts().length, selected ->
                command.getHostConfig().withPortBindings(java.util.stream.IntStream.range(0, command.getExposedPorts().length)
                        .mapToObj(index -> new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                                .bindIpAndPortRange("127.0.0.1", selected.first(), selected.last()), command.getExposedPorts()[index])).toList())));
        waitingFor(new HttpWaitStrategy() {
            @Override protected void waitUntilReady() {
                try { super.waitUntilReady(); }
                catch (RuntimeException failure) { capture(failure); throw failure; }
            }
        }.forPath("/version").forPort(8474).forStatusCode(200));
    }
    private void capture(Throwable failure) {
        var details = new LinkedHashMap<String, String>();
        try {
            var state = getDockerClient().inspectContainerCmd(getContainerId()).exec();
            details.put("containerId", state.getId()); details.put("imageId", state.getImageId());
            details.put("state", state.getState().getStatus()); details.put("startedAt", state.getState().getStartedAt());
            details.put("controlPort", getMappedPort(8474).toString());
            details.put("publishedPorts", DiagnosticEvidence.formatBindings(state.getNetworkSettings().getPorts().getBindings(),
                    binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
            String logs = getLogs(); details.put("serverLogs", logs.substring(Math.max(0, logs.length() - 16384)));
        } catch (Exception diagnostic) { failure.addSuppressed(diagnostic); }
        try {
            var path = DiagnosticEvidence.write("toxiproxy-startup", failure, details, List.of());
            failure.addSuppressed(new IllegalStateException("Protected pre-teardown sidecar evidence: " + path));
        } catch (Exception diagnostic) { failure.addSuppressed(diagnostic); }
    }
}
