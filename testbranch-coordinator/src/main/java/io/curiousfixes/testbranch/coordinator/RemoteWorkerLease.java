package io.curiousfixes.testbranch.coordinator;

import java.util.Objects;

public record RemoteWorkerLease(
        String requestId,
        String workerName,
        String databaseName,
        String roleName,
        String jdbcUrl,
        String username,
        String password,
        String leaseToken,
        long processId,
        long processStartMillis,
        long generation,
        Environment environment) {
    public record Environment(String kafkaBootstrapServers, java.util.Map<String, String> topics,
                              String consumerGroup, String transactionalIdPrefix, String redisHost, int redisPort) { }
    public RemoteWorkerLease(String requestId, String workerName, String databaseName, String roleName,
                             String jdbcUrl, String username, String password, String leaseToken,
                             long processId, long processStartMillis, long generation) {
        this(requestId, workerName, databaseName, roleName, jdbcUrl, username, password, leaseToken,
                processId, processStartMillis, generation, null);
    }
    public RemoteWorkerLease {
        Objects.requireNonNull(requestId);
        Objects.requireNonNull(workerName);
        Objects.requireNonNull(databaseName);
        Objects.requireNonNull(roleName);
        Objects.requireNonNull(jdbcUrl);
        Objects.requireNonNull(username);
        Objects.requireNonNull(password);
        Objects.requireNonNull(leaseToken);
    }

    @Override public String toString() {
        return "RemoteWorkerLease[requestId=" + requestId + ", databaseName=" + databaseName
                + ", generation=" + generation + ", credentials=REDACTED]";
    }
}
