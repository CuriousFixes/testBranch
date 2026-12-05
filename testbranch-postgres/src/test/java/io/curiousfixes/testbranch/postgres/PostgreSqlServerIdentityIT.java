package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PostgreSqlServerIdentityIT {
    @Test void acknowledgedStartupIdentitySurvivesTestcontainersFailedStartCleanup() throws Exception {
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var peer = PostgreSqlTestBranch.builder().start()) {
            peer.initializeBaseline("SELECT 1");
            int port = Integer.parseInt(docker.inspectContainerCmd(peer.containerId()).exec().getNetworkSettings().getPorts()
                    .getBindings().get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec());
            var failure = assertThrows(PostgreSqlTestBranchException.class, () -> PostgreSqlTestBranch.builder()
                    .portBindings(command -> command.getHostConfig().withPortBindings(new com.github.dockerjava.api.model.PortBinding(
                            com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1", port),
                            com.github.dockerjava.api.model.ExposedPort.tcp(5432)))).start());
            var match = java.util.regex.Pattern.compile("acknowledgedContainerId=([a-f0-9]{64})").matcher(failure.getMessage());
            assertTrue(match.find(), "Startup must retain its creation-acknowledged immutable identity");
            String failedId = match.group(1); assertNotEquals(peer.containerId(), failedId);
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(failedId).exec());
            try (var healthy = peer.acquire("still-owned")) { assertFalse(healthy.isClosed()); }
        }
    }
    @Test void mismatchedRegisteredServerIdentityRefusesAdministrativeWrites() throws Exception {
        try (var owner = PostgreSqlTestBranch.builder().expectedIdentity(actual -> "0").start()) {
            var failure = assertThrows(PostgreSqlTestBranchException.class, () -> owner.initializeBaseline("CREATE TABLE should_not_exist(id int)"));
            var sql = assertInstanceOf(java.sql.SQLException.class, failure.getCause());
            assertEquals("08006", sql.getSQLState());
            assertTrue(sql.getMessage().contains("server identity mismatch"));
            var docker = org.testcontainers.DockerClientFactory.instance().client();
            var command = docker.execCreateCmd(owner.containerId()).withAttachStdout(true).withAttachStderr(true)
                    .withCmd("psql", "-U", "postgres", "-d", "postgres", "-Atc",
                            "SELECT count(*) FROM pg_database WHERE datname='testbranch_baseline'").exec();
            var text = new StringBuilder();
            try (var callback = new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
                @Override public void onNext(com.github.dockerjava.api.model.Frame frame) {
                    text.append(new String(frame.getPayload(), java.nio.charset.StandardCharsets.UTF_8));
                }
            }) {
                docker.execStartCmd(command.getId()).exec(callback);
                assertTrue(callback.awaitCompletion(5, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(0L, docker.inspectExecCmd(command.getId()).exec().getExitCodeLong());
            }
            assertEquals("0", text.toString().strip(), "Identity verification must precede CREATE DATABASE");
        }
    }
}
