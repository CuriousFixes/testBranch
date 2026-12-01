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
        long generation) {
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
}
