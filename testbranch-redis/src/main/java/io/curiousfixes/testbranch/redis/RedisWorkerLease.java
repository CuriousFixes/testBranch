package io.curiousfixes.testbranch.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.testcontainers.containers.GenericContainer;

public final class RedisWorkerLease implements AutoCloseable {
    private final RedisTestBranch owner;
    private final String requestId;
    private final String workerName;
    private final String leaseName;
    private final String host;
    private final int port;
    private final RedisClient client;
    private final GenericContainer<?> container;
    private final String containerId;
    private final StatefulRedisConnection<String, String> connection;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean cleanupPending;

    RedisWorkerLease(RedisTestBranch owner, String requestId, String workerName, String leaseName,
                     GenericContainer<?> container, String host, int port,
                     RedisClient client,
                     StatefulRedisConnection<String, String> connection) {
        this.owner = Objects.requireNonNull(owner);
        this.requestId = Objects.requireNonNull(requestId);
        this.workerName = Objects.requireNonNull(workerName);
        this.leaseName = Objects.requireNonNull(leaseName);
        this.host = Objects.requireNonNull(host);
        this.port = port;
        this.container = Objects.requireNonNull(container);
        this.containerId = Objects.requireNonNull(container.getContainerId());
        this.client = Objects.requireNonNull(client);
        this.connection = Objects.requireNonNull(connection);
    }

    public String requestId() {
        return requestId;
    }

    public String workerName() {
        return workerName;
    }

    public String host() {
        return host;
    }
    public String containerId() { return containerId; }

    public int port() {
        return port;
    }

    public String uri() {
        return "redis://" + host + ":" + port;
    }

    String leaseName() {
        return leaseName;
    }

    public StatefulRedisConnection<String, String> connection() {
        return connection;
    }

    public boolean isClosed() {
        return closed.get();
    }

    public boolean isCleanupPending() {
        return cleanupPending;
    }

    void markCleanupStarted() {
        cleanupPending = true;
        closed.set(false);
    }

    void markCleaned() {
        cleanupPending = false;
        closed.set(true);
    }

    void markCleanupFailed() {
        cleanupPending = true;
        closed.set(false);
    }

    @Override
    public void close() {
        if (isClosed()) {
            return;
        }
        owner.closeLease(this);
    }

    RedisClient client() {
        return client;
    }

    GenericContainer<?> container() {
        return container;
    }
}
