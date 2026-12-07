package io.curiousfixes.testbranch.coordinator;

import com.sun.net.httpserver.*;
import io.curiousfixes.testbranch.postgres.*;
import io.curiousfixes.testbranch.kafka.*;
import io.curiousfixes.testbranch.redis.*;
import io.curiousfixes.testbranch.core.*;
import java.io.IOException;
import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;
import io.curiousfixes.testbranch.core.internal.InfrastructurePhase.Phase;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Loopback bearer capability for cooperating processes under one trusted local OS account. */
public final class PostgreSqlCoordinator implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(PostgreSqlCoordinator.class.getName());
    private final PostgreSqlTestBranch manager;
    private final String token;
    private final Path directory;
    private final HttpServer server;
    private final ExecutorService executor;
    private final ScheduledThreadPoolExecutor bodyDeadlines = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "testbranch-http-deadline"); thread.setDaemon(true); return thread;
    });
    private final ManifestWriter writer;
    private final DiagnosticJournal diagnostics;
    private final Semaphore diagnosticCapture = new Semaphore(1);
    private final Duration requestBodyTimeout;
    private final String baselineHash;
    private final KafkaTestBranch kafka;
    private final RedisTestBranch redis;
    private final List<String> kafkaTopics;
    private final Map<String, Request> requests = new LinkedHashMap<>();
    private final Object lifecycle = new Object();
    private volatile boolean stopping;
    private boolean destroyed;
    private long generation;

    private PostgreSqlCoordinator(Builder builder) throws IOException {
        token = builder.coordinatorToken;
        directory = PrivateFiles.runDirectory(builder.manifestDirectory);
        writer = builder.writer;
        diagnostics = new DiagnosticJournal(directory, builder.diagnosticSink, builder.diagnosticEnricher);
        requestBodyTimeout = builder.requestBodyTimeout;
        baselineHash = Protocol.baselineHash(builder.baselineSql);
        bodyDeadlines.setRemoveOnCancelPolicy(true);
        kafkaTopics = List.copyOf(builder.kafkaTopics);
        manager = PostgreSqlTestBranch.builder().baselineDatabaseName(builder.baselineDatabaseName)
                .operationTimeout(builder.operationTimeout).shutdownTimeout(builder.shutdownTimeout)
                .maximumPoolSize(builder.maximumPoolSize).start();
        HttpServer created = null;
        ExecutorService workers = null;
        KafkaTestBranch startedKafka = null;
        RedisTestBranch startedRedis = null;
        try {
            manager.initializeBaseline(builder.baselineSql);
            if (!kafkaTopics.isEmpty()) startedKafka = KafkaTestBranch.builder().operationTimeout(builder.operationTimeout).start();
            if (builder.redis) startedRedis = RedisTestBranch.builder().operationTimeout(builder.operationTimeout).start();
            kafka = startedKafka;
            redis = startedRedis;
            // Bind the same explicit IPv4 loopback address advertised to clients.
            created = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 32);
            workers = new ThreadPoolExecutor(builder.requestThreads, builder.requestThreads, 30,
                    TimeUnit.SECONDS, new ArrayBlockingQueue<>(builder.requestQueueCapacity), r -> {
                Thread thread = new Thread(r, "testbranch-coordinator-http"); thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.CallerRunsPolicy()); // Bounded backpressure on the HTTP dispatcher.
            server = created; executor = workers;
            server.setExecutor(executor);
            server.createContext("/acquire", this::acquire);
            server.createContext("/release", this::release);
            server.createContext("/inspect", this::inspect);
            Map<String,Object> ownership = new LinkedHashMap<>();
            ownership.put("coordinatorPid", ProcessHandle.current().pid());
            ownership.put("postgresContainerId", manager.containerId());
            if (kafka != null) ownership.put("kafkaContainerId", kafka.containerId());
            writer.write(PrivateFiles.contained(directory, "owner.json"), Protocol.encode(ownership));
            server.start();
        } catch (IOException | RuntimeException failure) {
            if (created != null) created.stop(0);
            if (workers != null) workers.shutdownNow();
            bodyDeadlines.shutdownNow();
            if (startedRedis != null) try { startedRedis.close(); } catch (RuntimeException e) { failure.addSuppressed(e); }
            if (startedKafka != null) try { startedKafka.close(); } catch (RuntimeException e) { failure.addSuppressed(e); }
            try { manager.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    public static Builder builder() { return new Builder(); }
    public String testOnlyToken() { return token; }
    public int port() { return server.getAddress().getPort(); }
    public String coordinatorUrl() { return "http://127.0.0.1:" + port(); }
    public Path manifestDirectory() { return directory; }
    public Path writeDiscoveryFile() throws IOException {
        synchronized (lifecycle) {
            if (stopping) throw new IOException("Coordinator is stopping.");
            Path path = PrivateFiles.contained(directory, "coordinator.json");
            writer.write(path, Protocol.encode(Map.of("url", coordinatorUrl(), "token", token)));
            return path;
        }
    }

    private void acquire(HttpExchange exchange) throws IOException {
        if (!permit(exchange, "POST")) return;
        Protocol.Acquire input;
        try {
            input = Protocol.decode(body(exchange), Protocol.Acquire.class);
            validateId(input.requestId());
            if (input.workerName() == null || input.workerName().isBlank() || input.workerName().length() > 1024
                    || input.processId() <= 0 || input.processStartMillis() <= 0) throw new IllegalArgumentException();
            if (input.baselineSha256() != null && !input.baselineSha256().matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
        } catch (Exception invalid) { respond(exchange, 400, Map.of("error", "invalid_request")); return; }
        if (input.baselineSha256() != null && !input.baselineSha256().equals(baselineHash)) {
            respond(exchange, 409, Map.of("error", "baseline_mismatch")); return;
        }

        String traceId;
        try { traceId = traceId(exchange); }
        catch (IllegalArgumentException invalid) { respond(exchange, 400, Map.of("error", "invalid_trace_nonce")); return; }
        InfrastructurePhase.moment(traceId, Phase.SERVER_QUEUE_ARRIVAL);
        try (var overall = InfrastructurePhase.start(traceId, Phase.SERVER_ACQUIRE);
             var queued = InfrastructurePhase.start(traceId, Phase.SERVER_QUEUE)) {
            try {
                synchronized (lifecycle) {
                    queued.success(); queued.close();
                    if (stopping) { respond(exchange, 409, Map.of("error", "coordinator_stopping")); return; }
                    Request previous = requests.get(input.requestId());
                    if (previous != null) {
                        if (!previous.input.equals(input)) { respond(exchange, 409, Map.of("error", "request_identity_conflict")); return; }
                        if (previous.state != State.ACTIVE) { respond(exchange, 409, Map.of("error", "stale_request")); return; }
                        respondTraced(exchange, 200, previous.remote, traceId); overall.success(); return;
                    }
                    if (requests.size() >= 4096) { respond(exchange, 429, Map.of("error", "run_capacity_exhausted")); return; }
                    Request request = new Request(input);
                    requests.put(input.requestId(), request); // Reservation and registration use one lifecycle lock.
                    try {
                        List<ResourceProvider> providers = new ArrayList<>();
                        providers.add(() -> InfrastructurePhase.measure(traceId, Phase.SERVER_POSTGRES, () -> manager.acquire(input.workerName())));
                        if (kafka != null) providers.add(() -> InfrastructurePhase.measure(traceId, Phase.SERVER_KAFKA, () -> kafka.acquireByRequestId(input.requestId(), input.workerName(), kafkaTopics.toArray(String[]::new))));
                        if (redis != null) providers.add(() -> InfrastructurePhase.measure(traceId, Phase.SERVER_REDIS, () -> redis.acquireByRequestId(input.requestId(), input.workerName())));
                        try { request.environment = WorkerEnvironment.acquire(providers); }
                        catch (WorkerEnvironment.WorkerEnvironmentException e) { request.environment = e.environment(); throw e; }
                        request.local = request.environment.lease(0, PostgreSqlWorkerLease.class);
                        int index = 1;
                        KafkaWorkerLease kafkaLease = kafka == null ? null : request.environment.lease(index++, KafkaWorkerLease.class);
                        RedisWorkerLease redisLease = redis == null ? null : request.environment.lease(index, RedisWorkerLease.class);
                        var local = request.local;
                        request.remote = new RemoteWorkerLease(input.requestId(), input.workerName(), local.databaseName(),
                                local.roleName(), local.jdbcUrl(), local.roleName(), local.dataSource().getPassword(),
                                UUID.randomUUID().toString(), input.processId(), input.processStartMillis(), ++generation,
                                new RemoteWorkerLease.Environment(kafkaLease == null ? null : kafkaLease.bootstrapServers(),
                                        kafkaLease == null ? Map.of() : kafkaLease.topicMappings(),
                                        kafkaLease == null ? null : kafkaLease.consumerGroup(),
                                        kafkaLease == null ? null : kafkaLease.transactionalIdPrefix(),
                                        redisLease == null ? null : redisLease.host(), redisLease == null ? 0 : redisLease.port()));
                        request.state = State.ACTIVE;
                        InfrastructurePhase.measure(traceId, Phase.SERVER_MANIFEST, () -> { manifest(request); return null; });
                        if (stopping) throw new CoordinatorException("Shutdown during provisioning.");
                    } catch (Exception failure) {
                        overall.failure(failure);
                        request.state = State.CLEANUP_PENDING;
                        try {
                            if (request.environment != null) request.environment.close();
                            boolean pending = (kafka != null && kafka.unresolvedRequestIds().contains(input.requestId()))
                                    || (redis != null && redis.unresolvedRequestIds().contains(input.requestId()));
                            request.state = pending ? State.CLEANUP_PENDING : State.FAILED;
                        }
                        catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                        try { manifest(request); } catch (IOException diagnostic) { if (diagnostic != failure) failure.addSuppressed(diagnostic); }
                        LOG.log(System.Logger.Level.WARNING, "Acquisition failed; sanitized cause types: {0}", failureSummary(failure));
                        respondTraced(exchange, 503, Map.of("error", "acquisition_failed", "requestId", input.requestId()), traceId);
                        return;
                    }
                    // A lost response preserves ACTIVE state so the same authenticated request can retry.
                    respondTraced(exchange, 200, request.remote, traceId);
                    overall.success();
                }
            } catch (IOException | RuntimeException | Error original) { overall.failure(original); throw original; }
        }
    }

    private void release(HttpExchange exchange) throws IOException {
        if (!permit(exchange, "POST")) return;
        Protocol.Release input;
        try {
            input = Protocol.decode(body(exchange), Protocol.Release.class); validateId(input.requestId());
            if (input.leaseToken() == null || input.leaseToken().length() > 128) throw new IllegalArgumentException();
        } catch (Exception invalid) { respond(exchange, 400, Map.of("error", "invalid_request")); return; }
        Request failedRequest = null;
        Throwable providerFailure = null;
        String failureCorrelation = null;
        Map<String, Object> failureOwnership = null;
        List<String> failureSecrets = null;
        synchronized (lifecycle) {
            Request request = requests.get(input.requestId());
            if (request == null) { respond(exchange, 404, Map.of("error", "unknown_request")); return; }
            if (request.remote == null || !secretEquals(input.leaseToken(), request.remote.leaseToken())) {
                respond(exchange, 403, Map.of("error", "lease_token_mismatch")); return;
            }
            try {
                if (request.state != State.RELEASED) {
                    request.state = State.CLEANUP_PENDING;
                    request.environment.close();
                    request.state = State.RELEASED;
                }
                // Retry also repeats deletion if the previous release cleaned resources but lost manifest deletion.
                Files.deleteIfExists(path(request));
                respond(exchange, 200, Map.of("released", true));
            } catch (Exception failure) {
                String correlation = UUID.randomUUID().toString();
                request.failures.begin(correlation, failure.getClass().getName());
                request.correlationId = correlation;
                try { manifest(request); } catch (IOException diagnostic) { if (diagnostic != failure) failure.addSuppressed(diagnostic); }
                failureSecrets = new ArrayList<>(); failureSecrets.add(token);
                for (Request retained : requests.values()) if (retained.remote != null) {
                    failureSecrets.add(retained.remote.password()); failureSecrets.add(retained.remote.leaseToken());
                }
                failedRequest = request; providerFailure = failure; failureCorrelation = correlation;
                failureOwnership = diagnostic(request);
            }
        }
        if (providerFailure != null) {
            String status = retainFailure(failedRequest.failures, failureCorrelation, failureOwnership, providerFailure, failureSecrets);
            LOG.log(System.Logger.Level.WARNING, "Cleanup pending; correlationId={0}; diagnosticStatus={1}", failureCorrelation, status);
            respond(exchange, 503, Map.of("error", "cleanup_pending", "requestId", input.requestId(),
                    "correlationId", failureCorrelation, "diagnosticStatus", status));
        }
    }

    private String retainFailure(DiagnosticJournal.History history, String correlation, Map<String, Object> ownership,
                                  Throwable failure, Collection<String> secrets) {
        CompletableFuture<Void> completion;
        boolean admitted = diagnosticCapture.tryAcquire();
        try {
            Map<String, Object> report;
            if (admitted) report = FailureReport.base(correlation, "release", ownership, failure, secrets);
            else {
                report = FailureReport.base(correlation, "release", ownership, null, List.of());
                report.put("exception", Map.of("type", failure.getClass().getName(), "unavailable", List.of("captureBusy")));
            }
            completion = diagnostics.record(history, correlation, Protocol.encode(report));
        } catch (Throwable diagnosticFailure) {
            return "SNAPSHOT_UNAVAILABLE"; // Ownership and first/latest correlation metadata remain in the request ledger.
        } finally { if (admitted) diagnosticCapture.release(); }
        try { completion.get(2, TimeUnit.SECONDS); return "STORED"; }
        catch (TimeoutException pending) { return "PENDING"; } // A client deadline never cancels the tracked server task.
        catch (InterruptedException pending) { Thread.currentThread().interrupt(); return "PENDING"; }
        catch (ExecutionException unavailable) { return "CAPTURE_UNAVAILABLE"; }
    }
    private void inspect(HttpExchange exchange) throws IOException {
        if (!permit(exchange, "GET")) return;
        synchronized (lifecycle) {
            List<Map<String, Object>> leases = new ArrayList<>();
            for (Request request : requests.values()) {
                if (request.state == State.ACTIVE || request.state == State.CLEANUP_PENDING) leases.add(diagnostic(request));
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("leases", leases); result.put("closed", stopping);
            var diagnosticStatus = diagnostics.status();
            if ("diagnostics".equals(exchange.getRequestURI().getRawQuery()))
                result.put("diagnostics", diagnosticStatus);
            if ("diagnostics".equals(exchange.getRequestURI().getRawQuery()))
                result.put("phaseRecordingFailures", InfrastructurePhase.recordingFailures());
            if ("diagnostics".equals(exchange.getRequestURI().getRawQuery()))
                result.put("providerDiagnostics", io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.status());
            respond(exchange, 200, result);
        }
    }
    private boolean permit(HttpExchange exchange, String method) throws IOException {
        var headers = exchange.getRequestHeaders().get("Authorization");
        if (headers == null || headers.size() != 1 || !secretEquals(headers.getFirst(), "Bearer " + token)) {
            respond(exchange, 401, Map.of("error", "unauthorized")); return false;
        }
        if (!method.equals(exchange.getRequestMethod())) { respond(exchange, 405, Map.of("error", "method_not_allowed")); return false; }
        if (!exchange.getRequestURI().getPath().equals(exchange.getHttpContext().getPath())) {
            respond(exchange, 404, Map.of("error", "unknown_path")); return false;
        }
        return true;
    }
    private static boolean secretEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    /** No exception messages, paths, SQL text, credentials or capability values. */
    static String failureSummary(Throwable failure) {
        var pending = new ArrayDeque<Map<?, ?>>();
        pending.add(io.curiousfixes.testbranch.core.internal.ThrowableSnapshot.capture(failure, List.of()));
        List<String> types = new ArrayList<>();
        while (!pending.isEmpty()) {
            var next = pending.removeFirst();
            if (next.get("type") instanceof String type && !type.isEmpty()) {
                if (next.get("sqlState") instanceof String state) type += "[SQLSTATE=" + state + "]";
                types.add(type);
            }
            if (next.get("cause") instanceof Map<?, ?> nested) pending.add(nested);
            if (next.get("suppressed") instanceof List<?> children)
                for (Object child : children) if (child instanceof Map<?, ?> nested) pending.add(nested);
        }
        return types.toString();
    }

    private byte[] body(HttpExchange exchange) throws IOException {
        var deadline = bodyDeadlines.schedule(exchange::close, requestBodyTimeout.toMillis(), TimeUnit.MILLISECONDS);
        try (var stream = exchange.getRequestBody()) {
            byte[] bytes = stream.readNBytes(16_385);
            if (bytes.length > 16_384) throw new IOException("Request exceeds body limit.");
            return bytes;
        } finally { deadline.cancel(false); }
    }
    static void validateId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid request ID.");
    }
    private Path path(Request request) throws IOException {
        validateId(request.input.requestId());
        return PrivateFiles.contained(directory, "lease-" + request.input.requestId() + ".json");
    }
    private Map<String, Object> diagnostic(Request request) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("requestId", request.input.requestId()); info.put("workerName", request.input.workerName());
        info.put("state", request.state.name()); info.put("processId", request.input.processId());
        if (request.correlationId != null) info.put("correlationId", request.correlationId);
        info.putAll(request.failures.summary());
        info.put("postgresContainerId", manager.containerId());
        if (kafka != null) info.put("kafkaContainerId", kafka.containerId());
        if (redis != null) {
            String redisId = redis.unresolvedContainers().get(request.input.requestId());
            if (redisId != null) info.put("redisContainerId", redisId);
        }
        if (kafka != null) info.put("kafkaCleanupPending", kafka.unresolvedRequestIds().contains(request.input.requestId()));
        if (redis != null) info.put("redisCleanupPending", redis.unresolvedRequestIds().contains(request.input.requestId()));
        if (request.remote != null) {
            info.put("databaseName", request.remote.databaseName()); info.put("roleName", request.remote.roleName());
            info.put("generation", request.remote.generation());
            info.put("postgresEndpoint", request.remote.jdbcUrl());
        }
        return info;
    }
    private void manifest(Request request) throws IOException { writer.write(path(request), Protocol.encode(diagnostic(request))); }
    private static String traceId(HttpExchange exchange) {
        var values = exchange.getRequestHeaders().get(InfrastructurePhase.NONCE_HEADER);
        String nonce = values == null ? UUID.randomUUID().toString() : values.size() == 1 ? values.getFirst() : null;
        if (!InfrastructurePhase.canonicalUuid(nonce)) throw new IllegalArgumentException("Invalid trace nonce");
        return InfrastructurePhase.requestTraceId(nonce);
    }
    private static void respondTraced(HttpExchange exchange, int status, Object value, String traceId) throws IOException {
        try (var scope = InfrastructurePhase.start(traceId, Phase.SERVER_RESPONSE)) {
            scope.httpStatus(status);
            try { respond(exchange, status, value); scope.success(); }
            catch (IOException | RuntimeException | Error original) { scope.failure(original); throw original; }
        }
    }
    private static void respond(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] bytes = Protocol.encode(value).getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        }
    }

    @Override public void close() {
        stopping = true;
        server.stop(0);
        executor.shutdownNow();
        bodyDeadlines.shutdownNow();
        synchronized (lifecycle) {
            try {
                if (!destroyed) {
                    Exception first = null;
                    for (AutoCloseable provider : new AutoCloseable[]{redis, kafka, manager}) {
                        if (provider == null) continue;
                        try { provider.close(); } catch (Exception e) { if (first == null) first = e; else first.addSuppressed(e); }
                    }
                    if (first != null) throw first;
                }
                destroyed = true;
                for (Request request : requests.values()) {
                    request.state = State.RELEASED;
                    try { Files.deleteIfExists(path(request)); } catch (IOException e) {
                        throw new CoordinatorException("Infrastructure destroyed but manifest removal failed.", e);
                    }
                }
                Files.deleteIfExists(PrivateFiles.contained(directory, "coordinator.json"));
            } catch (Exception failure) {
                if (!destroyed) {
                    for (Request request : requests.values()) {
                        if (request.state == State.ACTIVE) request.state = State.CLEANUP_PENDING;
                        try { manifest(request); } catch (IOException e) { failure.addSuppressed(e); }
                    }
                }
                throw new CoordinatorException("Coordinator cleanup failed; ledger retained for retry.", failure);
            }
        }
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) throw new CoordinatorException("HTTP executor did not terminate.");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new CoordinatorException("Interrupted during shutdown.", e); }
        diagnostics.close();
    }
    enum State { RESERVED, ACTIVE, CLEANUP_PENDING, RELEASED, FAILED }
    private static final class Request {
        final Protocol.Acquire input;
        PostgreSqlWorkerLease local;
        WorkerEnvironment environment;
        RemoteWorkerLease remote;
        State state = State.RESERVED;
        final DiagnosticJournal.History failures = new DiagnosticJournal.History();
        String correlationId;
        Request(Protocol.Acquire input) { this.input = input; }
    }
    @FunctionalInterface interface ManifestWriter { void write(Path path, String body) throws IOException; }
    public static final class Builder {
        private String baselineDatabaseName = "testbranch_baseline", baselineSql;
        private String coordinatorToken = UUID.randomUUID().toString();
        private Path manifestDirectory = Path.of(System.getProperty("user.home"), ".testbranch", "coordinator");
        private Duration operationTimeout = Duration.ofSeconds(30), shutdownTimeout = Duration.ofSeconds(30);
        private Duration requestBodyTimeout = Duration.ofSeconds(30);
        private int maximumPoolSize = 10, requestThreads = 8, requestQueueCapacity = 32;
        private ManifestWriter writer = PrivateFiles::writeAtomic;
        private DiagnosticJournal.Sink diagnosticSink = PrivateFiles::writeAtomic;
        private DiagnosticJournal.Enricher diagnosticEnricher = FailureReport::enrich;
        private List<String> kafkaTopics = List.of();
        private boolean redis;
        public Builder kafkaTopics(String... topics) {
            if (topics == null || topics.length > 256) throw new IllegalArgumentException("Supply at most 256 topics.");
            var unique = new LinkedHashSet<String>();
            for (String topic : topics) if (topic == null || topic.isBlank() || !unique.add(topic)) throw new IllegalArgumentException("Topics must be nonblank and distinct.");
            kafkaTopics = List.copyOf(unique); return this;
        }
        public Builder redis(boolean enabled) { redis = enabled; return this; }
        public Builder baselineDatabaseName(String value) { baselineDatabaseName = Objects.requireNonNull(value); return this; }
        public Builder baselineSql(String value) { baselineSql = Objects.requireNonNull(value); return this; }
        public Builder coordinatorToken(String value) {
            if (Objects.requireNonNull(value).length() < 32) throw new IllegalArgumentException("Use a coordinator token of at least 32 characters.");
            coordinatorToken = value; return this;
        }
        public Builder manifestDirectory(Path value) { manifestDirectory = Objects.requireNonNull(value); return this; }
        public Builder operationTimeout(Duration value) { positive(value); operationTimeout = value; return this; }
        public Builder shutdownTimeout(Duration value) { positive(value); shutdownTimeout = value; return this; }
        public Builder requestBodyTimeout(Duration value) { positive(value); requestBodyTimeout = value; return this; }
        public Builder maximumPoolSize(int value) { positive(value); maximumPoolSize = value; return this; }
        public Builder requestThreads(int value) { positive(value); requestThreads = value; return this; }
        public Builder requestQueueCapacity(int value) { positive(value); requestQueueCapacity = value; return this; }
        Builder diagnosticSink(DiagnosticJournal.Sink value) { diagnosticSink = Objects.requireNonNull(value); return this; }
        Builder diagnosticEnricher(DiagnosticJournal.Enricher value) { diagnosticEnricher = Objects.requireNonNull(value); return this; }
        Builder writer(ManifestWriter value) { writer = value; return this; }
        private static void positive(Duration value) { if (Objects.requireNonNull(value).toMillis() < 1) throw new IllegalArgumentException("Timeout must be positive."); }
        private static void positive(int value) { if (value < 1) throw new IllegalArgumentException("Value must be positive."); }
        public PostgreSqlCoordinator start() throws IOException {
            if (baselineSql == null || baselineSql.isBlank()) throw new IllegalArgumentException("baselineSql is required.");
            return new PostgreSqlCoordinator(this);
        }
    }
}
