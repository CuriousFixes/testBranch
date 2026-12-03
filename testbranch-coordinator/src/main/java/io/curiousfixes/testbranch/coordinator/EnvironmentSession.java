package io.curiousfixes.testbranch.coordinator;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Supplier;

/** Context/class-scoped lease with retryable acquisition identity and local-owner cleanup. */
public final class EnvironmentSession implements AutoCloseable {
    private static final Map<Configuration, Local> LOCALS = new HashMap<>();
    private final CoordinatorClient client;
    private final RemoteWorkerLease lease;
    private final Configuration configuration;
    private final Local local;
    private boolean released, referenceReleased, closed;

    private EnvironmentSession(CoordinatorClient client, RemoteWorkerLease lease, Configuration configuration, Local local) {
        this.client = client; this.lease = lease; this.configuration = configuration; this.local = local;
    }
    public static EnvironmentSession open(Class<?> anchor, String script, String[] topics, boolean redis) throws Exception {
        return open(anchor, script, topics, redis, (sql, names, cache) -> {
            var owner = PostgreSqlCoordinator.builder().baselineSql(sql).kafkaTopics(names.toArray(String[]::new)).redis(cache).start();
            return new LocalOwner(() -> new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken()), owner);
        });
    }
    static EnvironmentSession open(Class<?> anchor, String script, String[] topics, boolean redis, OwnerFactory factory) throws Exception {
        String resource = script.startsWith("/") ? script : "/" + script;
        String sql;
        try (var input = anchor.getResourceAsStream(resource)) {
            if (input == null) throw new IllegalArgumentException("Missing baseline script: " + script);
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        var config = new Configuration(sql, List.of(topics), redis);
        String discovery = System.getProperty("testbranch.discoveryFile");
        Local local = null;
        CoordinatorClient client = null;
        RemoteWorkerLease acquired = null;
        try {
            if (discovery != null && !discovery.isBlank()) client = CoordinatorClient.fromDiscovery(Path.of(discovery));
            else {
                synchronized (LOCALS) {
                    local = LOCALS.get(config);
                    if (local != null && local.closing && local.references == 0) {
                        local.owner.close(); // A later open can retry failed startup cleanup.
                        LOCALS.remove(config, local);
                        local = null;
                    }
                    if (local == null) {
                        local = new Local(factory.start(sql, config.topics, redis));
                        LOCALS.put(config, local);
                    }
                    local.references++;
                }
                client = local.owner.clients.get();
            }
            var process = ProcessHandle.current();
            var request = new Protocol.Acquire(UUID.randomUUID().toString(), anchor.getName(), process.pid(),
                    process.info().startInstant().orElseThrow().toEpochMilli(), Protocol.baselineHash(sql));
            acquired = acquire(client, request);
            var env = acquired.environment();
            if (env == null || !env.topics().keySet().equals(new HashSet<>(config.topics)) || redis != (env.redisPort() > 0))
                throw new IllegalStateException("Owner provider configuration does not match annotation.");
            return new EnvironmentSession(client, acquired, config, local);
        } catch (Exception failure) {
            if (client != null) {
                if (acquired != null) try { client.release(acquired); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                client.close();
            }
            if (local != null) synchronized (LOCALS) {
                // A failed retry before reserving a reference must not decrement a zero count.
                if (local.references > 0) local.references--;
                if (local.references == 0) {
                    local.closing = true;
                    try { local.owner.close(); LOCALS.remove(config, local); }
                    catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                }
            }
            throw failure;
        }
    }
    private static RemoteWorkerLease acquire(CoordinatorClient client, Protocol.Acquire request) throws Exception {
        try { return sendAcquire(client, request); }
        catch (Exception first) {
            if (first instanceof InterruptedException || Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
                throw new PendingAcquisitionException(request, first);
            }
            if (!transportFailure(first)) throw first;
            try { return sendAcquire(client, request); }
            catch (Exception retry) {
                retry.addSuppressed(first);
                throw new PendingAcquisitionException(request, retry);
            }
        }
    }
    private static RemoteWorkerLease sendAcquire(CoordinatorClient client, Protocol.Acquire request) throws Exception {
        return client.acquire(request.requestId(), request.workerName(), request.processId(), request.processStartMillis(), request.baselineSha256());
    }
    private static boolean transportFailure(Throwable failure) {
        if (failure instanceof InterruptedException || Thread.currentThread().isInterrupted()) return false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof java.io.IOException || cause instanceof java.util.concurrent.TimeoutException) return true;
        return false;
    }
    /** Public recovery route for a startup failure that never returned a session handle. */
    public static void retryPendingLocalCleanup() throws Exception {
        synchronized (LOCALS) {
            Exception first = null;
            for (var entry : new ArrayList<>(LOCALS.entrySet())) {
                Local owner = entry.getValue();
                if (!owner.closing || owner.references != 0) continue;
                try { owner.owner.close(); LOCALS.remove(entry.getKey(), owner); }
                catch (Exception failure) { if (first == null) first = failure; else if (first != failure) first.addSuppressed(failure); }
            }
            if (first != null) throw first;
        }
    }
    public static Set<String> pendingLocalOwnerIds() {
        synchronized (LOCALS) {
            Set<String> ids = new LinkedHashSet<>();
            LOCALS.values().forEach(owner -> { if (owner.closing && owner.references == 0) ids.add(owner.id); });
            return Set.copyOf(ids);
        }
    }
    /** Retains the exact request after both transport attempts fail; no credentials are logged. */
    public static final class PendingAcquisitionException extends Exception {
        private final Protocol.Acquire request;
        PendingAcquisitionException(Protocol.Acquire request, Throwable cause) {
            super("Acquisition response unavailable; inspect/retry requestId=" + request.requestId(), cause); this.request = request;
        }
        public String requestId() { return request.requestId(); }
        public RemoteWorkerLease recover(CoordinatorClient client) throws Exception { return sendAcquire(client, request); }
    }
    public RemoteWorkerLease lease() { return lease; }
    public Map<String, Object> properties() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.datasource.url", lease.jdbcUrl());
        properties.put("spring.datasource.username", lease.username());
        properties.put("spring.datasource.password", lease.password());
        var env = lease.environment();
        if (env.kafkaBootstrapServers() != null) {
            properties.put("spring.kafka.bootstrap-servers", env.kafkaBootstrapServers());
            properties.put("spring.kafka.consumer.group-id", env.consumerGroup());
            properties.put("spring.kafka.producer.transaction-id-prefix", env.transactionalIdPrefix() + "-");
            env.topics().forEach((logical, physical) -> properties.put("testbranch.kafka.topics." + logical, physical));
        }
        if (env.redisPort() > 0) {
            properties.put("spring.data.redis.host", env.redisHost()); properties.put("spring.data.redis.port", env.redisPort());
            properties.put("spring.data.redis.database", 0);
        }
        return Map.copyOf(properties);
    }
    @Override public synchronized void close() throws Exception {
        if (closed) return;
        if (!released) { client.release(lease); released = true; client.close(); }
        if (local != null) synchronized (LOCALS) {
            if (!referenceReleased) { local.references--; referenceReleased = true; }
            if (local.references == 0) { local.closing = true; local.owner.close(); LOCALS.remove(configuration, local); }
        }
        client.close(); closed = true;
    }
    private record Configuration(String sql, List<String> topics, boolean redis) { }
    @FunctionalInterface interface OwnerFactory { LocalOwner start(String sql, List<String> topics, boolean redis) throws Exception; }
    record LocalOwner(Supplier<CoordinatorClient> clients, AutoCloseable cleanup) implements AutoCloseable {
        @Override public void close() throws Exception { cleanup.close(); }
    }
    private static final class Local {
        final String id = UUID.randomUUID().toString();
        final LocalOwner owner;
        int references;
        boolean closing;
        Local(LocalOwner owner) { this.owner = owner; }
    }
}
