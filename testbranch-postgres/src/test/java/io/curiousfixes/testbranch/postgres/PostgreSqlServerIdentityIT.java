package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PostgreSqlServerIdentityIT {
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
