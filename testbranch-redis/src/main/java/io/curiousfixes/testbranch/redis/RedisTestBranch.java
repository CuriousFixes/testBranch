package io.curiousfixes.testbranch.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

public final class RedisTestBranch implements AutoCloseable {
    private final String runId;
    private final String image;
    private final Duration operationTimeout;
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final Map<String, RedisWorkerLease> ownedLeases = new LinkedHashMap<>();
    private final ConcurrentMap<String, RedisWorkerLease> acquiredByRequest = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RedisReservation> reservations = new ConcurrentHashMap<>();
    private boolean closed;

    private RedisTestBranch(Builder builder) {
        this.runId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        this.operationTimeout = builder.operationTimeout;
        this.image = builder.image;
    }

    public static Builder builder() {
        return new Builder();
    }

    public RedisWorkerLease acquire(String workerName) {
        return acquireByRequestId(UUID.randomUUID().toString(), workerName);
    }

    public RedisWorkerLease acquireByRequestId(String requestId, String workerName) {
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new RedisTestBranchException("Redis request ID must contain 1-128 letters, digits, '_' or '-'.");
        }
        RedisWorkerLease existing = acquiredByRequest.get(requestId);
        if (existing != null) {
            if (!existing.workerName().equals(workerName)) {
                throw new RedisTestBranchException("Redis request ID '" + requestId
                        + "' was already used for another worker.");
            }
            return existing;
        }
        Objects.requireNonNull(workerName, "workerName");
        if (workerName.isBlank()) {
            throw new RedisTestBranchException("Worker name must not be blank.");
        }

        lifecycleLock.lock();
        try {
            if (closed) {
                throw new RedisTestBranchException("Cannot acquire Redis worker '" + workerName
                        + "' after shutdown has started.");
            }
            if (reservations.putIfAbsent(requestId, new RedisReservation(requestId, workerName)) != null) {
                throw new RedisTestBranchException("Redis acquisition request '" + requestId
                        + "' is already reserved.");
            }
        } finally {
            lifecycleLock.unlock();
        }

        GenericContainer<?> container = new GenericContainer<>(image)
                .withExposedPorts(6379);
        container.start();
        SocketOptions socketOptions = SocketOptions.builder()
                .connectTimeout(operationTimeout)
                .keepAlive(true)
                .build();
        RedisURI uri = RedisURI.builder()
                .withHost(container.getHost())
                .withPort(container.getMappedPort(6379))
                .build();
        RedisClient client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder()
                .socketOptions(socketOptions)
                .protocolVersion(ProtocolVersion.RESP2)
                .build());
        StatefulRedisConnection<String, String> connection = null;
        try {
            connection = client.connect();
            RedisCommands<String, String> commands = connection.sync();
            String pong = commands.ping();
            if (!"PONG".equalsIgnoreCase(pong)) {
                throw new RedisTestBranchException("Redis worker '" + workerName
                        + "' failed verification: ping returned '" + pong + "'.");
            }

            String opaqueLease = UUID.randomUUID().toString().replace("-", "");
            String leaseName = "tb-lease-" + opaqueLease;
            RedisWorkerLease lease = new RedisWorkerLease(
                    this, requestId, workerName, leaseName,
                    container, container.getHost(), container.getMappedPort(6379), client, connection);

            lifecycleLock.lock();
            try {
                if (closed) {
                    connection.close();
                    client.shutdown();
                    throw new RedisTestBranchException("Redis worker '" + workerName
                            + "' was provisioned during shutdown and was released.");
                }
                ownedLeases.put(leaseName, lease);
                acquiredByRequest.put(requestId, lease);
                reservations.remove(requestId);
            } finally {
                lifecycleLock.unlock();
            }
            return lease;
        } catch (RuntimeException exception) {
            reservations.remove(requestId);
            if (connection != null) {
                connection.close();
            }
            client.shutdown();
            container.stop();
            if (exception instanceof RedisTestBranchException redisException) {
                throw redisException;
            }
            throw new RedisTestBranchException("Failed to provision Redis worker '" + workerName
                    + "'.", exception);
        }
    }

    void closeLease(RedisWorkerLease lease) {
        lifecycleLock.lock();
        try {
            RedisWorkerLease owned = ownedLeases.get(lease.leaseName());
            if (owned != lease) {
                return;
            }
            owned.markCleanupStarted();
            try {
                owned.connection().close();
                owned.client().shutdown();
                owned.container().stop();
                ownedLeases.remove(owned.leaseName());
                acquiredByRequest.remove(owned.requestId(), owned);
                owned.markCleaned();
            } catch (RuntimeException exception) {
                owned.markCleanupFailed();
                throw new RedisTestBranchException("Redis cleanup failed for worker '"
                        + owned.workerName() + "'. Resource remains tracked and close() can be retried.", exception);
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    @Override
    public void close() {
        RedisTestBranchException firstFailure = null;
        lifecycleLock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            for (RedisWorkerLease lease : ownedLeases.values()) {
                try {
                    lease.connection().close();
                    lease.client().shutdown();
                    lease.container().stop();
                } catch (RuntimeException exception) {
                    RedisTestBranchException failure = new RedisTestBranchException(
                            "Redis cleanup failed for worker '" + lease.workerName() + "'.",
                            exception);
                    if (firstFailure == null) {
                        firstFailure = failure;
                    } else {
                        firstFailure.addSuppressed(failure);
                    }
                } finally {
                    if (lease.connection().isOpen()) {
                        lease.connection().close();
                    }
                    lease.client().shutdown();
                }
            }
            if (firstFailure != null) {
                throw firstFailure;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    private record RedisReservation(String requestId, String workerName) {
    }

    public static final class Builder {
        private String image = "redis:7.4-alpine";
        private Duration operationTimeout = Duration.ofSeconds(10);

        public Builder image(String image) {
            this.image = Objects.requireNonNull(image);
            return this;
        }

        public Builder operationTimeout(Duration operationTimeout) {
            this.operationTimeout = Objects.requireNonNull(operationTimeout);
            if (operationTimeout.isNegative() || operationTimeout.isZero()) {
                throw new IllegalArgumentException("operationTimeout must be positive.");
            }
            return this;
        }

        public RedisTestBranch start() {
            return new RedisTestBranch(this);
        }
    }
}
