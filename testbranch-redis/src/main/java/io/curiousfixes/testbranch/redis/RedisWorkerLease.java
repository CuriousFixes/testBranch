package io.curiousfixes.testbranch.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.testcontainers.containers.GenericContainer;

public final class RedisWorkerLease implements AutoCloseable {
    private final RedisTestBranch owner;
    private final String workerName;
    private final String leaseName;
    private final String host;
    private final int port;
    private final RedisClient client;
    private final GenericContainer<?> container;
    private final StatefulRedisConnection<String, String> connection;
    private final AtomicBoolean closed = new AtomicBoolean();

    RedisWorkerLease(RedisTestBranch owner, String workerName, String leaseName,
                     GenericContainer<?> container, String host, int port,
                     RedisClient client,
                     StatefulRedisConnection<String, String> connection) {
        this.owner = Objects.requireNonNull(owner);
        this.workerName = Objects.requireNonNull(workerName);
        this.leaseName = Objects.requireNonNull(leaseName);
        this.host = Objects.requireNonNull(host);
        this.port = port;
        this.container = Objects.requireNonNull(container);
        this.client = Objects.requireNonNull(client);
        this.connection = Objects.requireNonNull(connection);
    }

    public String workerName() {
        return workerName;
    }

    public String host() {
        return host;
    }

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
        return closed.get() || !connection.isOpen();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            owner.closeLease(this);
        }
    }

    RedisClient client() {
        return client;
    }

    GenericContainer<?> container() {
        return container;
    }
}
