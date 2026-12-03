package io.curiousfixes.testbranch.coordinator;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Properties;

public final class CoordinatorWorkerMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 5) {
            throw new IllegalArgumentException("Usage: baseUrl token requestId workerName value [hold|release]");
        }
        String baseUrl = args[0];
        String token = args[1];
        String requestId = args[2];
        String workerName = args[3];
        String value = args[4];
        boolean hold = args.length >= 6 && "hold".equalsIgnoreCase(args[5]);

        ProcessHandle handle = ProcessHandle.current();
        long processStartMillis = handle.info().startInstant()
                .orElseThrow(() -> new IllegalStateException("Process start identity is unavailable."))
                .toEpochMilli();
        try (CoordinatorClient client = new CoordinatorClient(baseUrl, token)) {
            RemoteWorkerLease lease = client.acquire(requestId, workerName,
                    handle.pid(), processStartMillis);
            RemoteWorkerLease retried = client.acquire(requestId, workerName,
                    handle.pid(), processStartMillis);
            if (lease.generation() != retried.generation()
                    || !lease.databaseName().equals(retried.databaseName())) {
                throw new IllegalStateException("Idempotent acquisition returned a different lease.");
            }

            Properties properties = new Properties();
            properties.setProperty("user", lease.username());
            properties.setProperty("password", lease.password());
            try (Connection connection = java.sql.DriverManager.getConnection(lease.jdbcUrl(), properties)) {
                connection.setAutoCommit(false);
                try (var statement = connection.prepareStatement("UPDATE account SET value = ? WHERE id = 1")) {
                    statement.setString(1, value);
                    statement.executeUpdate();
                }
                connection.commit();
            }

            System.out.println("ACQUIRED:" + lease.databaseName());
            System.out.flush();

            if (!hold) {
                client.release(lease);
            } else {
                System.out.println("HOLD:" + lease.databaseName());
                System.out.flush();
                Thread.sleep(Long.MAX_VALUE);
            }
        }
    }

    private CoordinatorWorkerMain() {
    }
}
