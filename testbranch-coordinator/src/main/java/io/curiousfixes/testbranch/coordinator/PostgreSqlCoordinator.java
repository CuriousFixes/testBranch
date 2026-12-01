package io.curiousfixes.testbranch.coordinator;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

public final class PostgreSqlCoordinator implements AutoCloseable {
    private final PostgreSqlTestBranch manager;
    private final String coordinatorToken;
    private final Path manifestDirectory;
    private final HttpServer server;
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final Map<String, ActiveLease> leasesByRequest = new ConcurrentHashMap<>();
    private final Map<String, ActiveLease> leasesByToken = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();

    private PostgreSqlCoordinator(Builder builder) throws IOException {
        this.coordinatorToken = builder.coordinatorToken;
        this.manifestDirectory = builder.manifestDirectory;
        Files.createDirectories(manifestDirectory);

        manager = PostgreSqlTestBranch.builder()
                .baselineDatabaseName(builder.baselineDatabaseName)
                .operationTimeout(builder.operationTimeout)
                .shutdownTimeout(builder.shutdownTimeout)
                .maximumPoolSize(builder.maximumPoolSize)
                .start();
        try {
            manager.initializeBaseline(builder.baselineSql);
        } catch (RuntimeException exception) {
            try {
                manager.close();
            } catch (RuntimeException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32);
        server.setExecutor(Executors.newFixedThreadPool(builder.requestThreads));
        server.createContext("/acquire", this::handleAcquire);
        server.createContext("/release", this::handleRelease);
        server.createContext("/inspect", this::handleInspect);
        server.start();
    }

    public static Builder builder() {
        return new Builder();
    }

    public String testOnlyToken() {
        return coordinatorToken;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String coordinatorUrl() {
        return "http://127.0.0.1:" + port();
    }

    public void writeDiscoveryFile() throws IOException {
        Path discovery = manifestDirectory.resolve("coordinator.json");
        String json = "{\"url\":\"" + escape(coordinatorUrl())
                + "\",\"token\":\"" + escape(coordinatorToken) + "\"}";
        writeAtomic(discovery, json);
    }

    private void handleAcquire(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            respond(exchange, 401, "{\"error\":\"unauthorized\"}");
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }

        try {
            Map<String, String> request = JsonParser.object(readBody(exchange));
            String requestId = required(request, "requestId");
            String workerName = required(request, "workerName");
            long processId = Long.parseLong(required(request, "processId"));
            long processStartMillis = Long.parseLong(required(request, "processStartMillis"));

            ActiveLease existing = leasesByRequest.get(requestId);
            if (existing != null) {
                if (existing.remoteLease.processId() != processId
                        || existing.remoteLease.processStartMillis() != processStartMillis) {
                    respond(exchange, 409, "{\"error\":\"request_id_reused_by_different_process\"}");
                    return;
                }
                respond(exchange, 200, encode(existing.remoteLease));
                return;
            }

            if (closed.get()) {
                respond(exchange, 409, "{\"error\":\"coordinator_closed\"}");
                return;
            }

            PostgreSqlWorkerLease localLease;
            lifecycleLock.lock();
            try {
                if (closed.get()) {
                    respond(exchange, 409, "{\"error\":\"coordinator_closed\"}");
                    return;
                }
                localLease = manager.acquire(workerName);
            } finally {
                lifecycleLock.unlock();
            }

            String leaseToken = UUID.randomUUID().toString();
            String jdbcUrl = localLease.jdbcUrl();
            RemoteWorkerLease remote = new RemoteWorkerLease(
                    requestId, workerName, localLease.databaseName(), localLease.roleName(),
                    jdbcUrl, localLease.roleName(), localLease.dataSource().getPassword(),
                    leaseToken, processId, processStartMillis, generation.incrementAndGet());
            ActiveLease active = new ActiveLease(remote, localLease);
            ActiveLease previous = leasesByRequest.putIfAbsent(requestId, active);
            if (previous != null) {
                lifecycleLock.lock();
                try {
                    localLease.close();
                } finally {
                    lifecycleLock.unlock();
                }
                respond(exchange, 200, encode(previous.remoteLease));
                return;
            }
            leasesByToken.put(leaseToken, active);
            writeManifest(active);
            respond(exchange, 200, encode(remote));
        } catch (Exception exception) {
            respond(exchange, 500, "{\"error\":\"acquisition_failed\",\"message\":\""
                    + escape(exception.getMessage() == null ? exception.getClass().getSimpleName()
                    : exception.getMessage()) + "\"}");
        }
    }

    private void handleRelease(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            respond(exchange, 401, "{\"error\":\"unauthorized\"}");
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        try {
            Map<String, String> request = JsonParser.object(readBody(exchange));
            String requestId = required(request, "requestId");
            String leaseToken = required(request, "leaseToken");
            ActiveLease active = leasesByRequest.get(requestId);
            if (active == null) {
                respond(exchange, 404, "{\"error\":\"lease_not_found\"}");
                return;
            }
            if (!leaseToken.equals(active.remoteLease.leaseToken())
                    || leasesByToken.get(leaseToken) != active) {
                respond(exchange, 403, "{\"error\":\"lease_token_mismatch\"}");
                return;
            }

            lifecycleLock.lock();
            try {
                active.localLease.close();
                leasesByRequest.remove(requestId, active);
                leasesByToken.remove(leaseToken, active);
            } finally {
                lifecycleLock.unlock();
            }
            deleteManifest(active);
            respond(exchange, 200, "{\"released\":true}");
        } catch (Exception exception) {
            respond(exchange, 500, "{\"error\":\"release_failed\",\"message\":\""
                    + escape(exception.getMessage() == null ? exception.getClass().getSimpleName()
                    : exception.getMessage()) + "\"}");
        }
    }

    private void handleInspect(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            respond(exchange, 401, "{\"error\":\"unauthorized\"}");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }

        StringBuilder json = new StringBuilder("{\"leases\":[");
        boolean first = true;
        for (ActiveLease lease : leasesByRequest.values()) {
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append('{')
                    .append("\"requestId\":\"").append(escape(lease.remoteLease.requestId())).append('\"')
                    .append(",\"workerName\":\"").append(escape(lease.remoteLease.workerName())).append('\"')
                    .append(",\"databaseName\":\"").append(escape(lease.remoteLease.databaseName())).append('\"')
                    .append(",\"generation\":").append(lease.remoteLease.generation())
                    .append('}');
        }
        json.append("],\"closed\":").append(closed.get()).append('}');
        respond(exchange, 200, json.toString());
    }

    private boolean authorized(HttpExchange exchange) {
        List<String> headers = exchange.getRequestHeaders().get("Authorization");
        if (headers == null || headers.size() != 1) {
            return false;
        }
        return headers.get(0).equals("Bearer " + coordinatorToken);
    }

    private void writeManifest(ActiveLease active) throws IOException {
        String json = encode(active.remoteLease);
        writeAtomic(manifestDirectory.resolve("lease-" + active.remoteLease.requestId() + ".json"), json);
    }

    private void deleteManifest(ActiveLease active) throws IOException {
        Files.deleteIfExists(manifestDirectory.resolve("lease-" + active.remoteLease.requestId() + ".json"));
    }

    private void writeAtomic(Path target, String json) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
        Files.writeString(temp, json, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String required(Map<String, String> request, String key) {
        String value = request.get(key);
        if (value == null || value.isBlank()) {
            throw new CoordinatorException("Missing required request field: " + key);
        }
        return value;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String encode(RemoteWorkerLease lease) {
        return "{" +
                "\"requestId\":\"" + escape(lease.requestId()) + "\"," +
                "\"workerName\":\"" + escape(lease.workerName()) + "\"," +
                "\"databaseName\":\"" + escape(lease.databaseName()) + "\"," +
                "\"roleName\":\"" + escape(lease.roleName()) + "\"," +
                "\"jdbcUrl\":\"" + escape(lease.jdbcUrl()) + "\"," +
                "\"username\":\"" + escape(lease.username()) + "\"," +
                "\"password\":\"" + escape(lease.password()) + "\"," +
                "\"leaseToken\":\"" + escape(lease.leaseToken()) + "\"," +
                "\"processId\":" + lease.processId() + "," +
                "\"processStartMillis\":" + lease.processStartMillis() + "," +
                "\"generation\":" + lease.generation() + "}";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        lifecycleLock.lock();
        try {
            for (ActiveLease active : new ArrayList<>(leasesByRequest.values())) {
                try {
                    active.localLease.close();
                    leasesByRequest.remove(active.remoteLease.requestId(), active);
                    leasesByToken.remove(active.remoteLease.leaseToken(), active);
                    deleteManifest(active);
                } catch (Exception exception) {
                    try {
                        String leaseJson = encode(active.remoteLease);
                        String unresolved = leaseJson.substring(0, leaseJson.length() - 1)
                                + ",\"cleanup\":\"unresolved\"}";
                        writeAtomic(manifestDirectory.resolve("unresolved-"
                                + active.remoteLease.requestId() + ".json"), unresolved);
                    } catch (Exception manifestException) {
                        exception.addSuppressed(manifestException);
                    }
                }
            }
            leasesByRequest.clear();
            leasesByToken.clear();
            server.stop(0);
            manager.close();
        } finally {
            lifecycleLock.unlock();
        }
    }

    private record ActiveLease(RemoteWorkerLease remoteLease, PostgreSqlWorkerLease localLease) {
    }

    public static final class Builder {
        private String baselineDatabaseName = "testbranch_baseline";
        private String baselineSql;
        private String coordinatorToken = UUID.randomUUID().toString();
        private Path manifestDirectory = Path.of(System.getProperty("java.io.tmpdir"),
                "testbranch-coordinator");
        private Duration operationTimeout = Duration.ofSeconds(30);
        private Duration shutdownTimeout = Duration.ofSeconds(30);
        private int maximumPoolSize = 10;
        private int requestThreads = 8;

        public Builder baselineDatabaseName(String baselineDatabaseName) {
            this.baselineDatabaseName = Objects.requireNonNull(baselineDatabaseName);
            return this;
        }

        public Builder baselineSql(String baselineSql) {
            this.baselineSql = Objects.requireNonNull(baselineSql);
            return this;
        }

        public Builder coordinatorToken(String coordinatorToken) {
            this.coordinatorToken = Objects.requireNonNull(coordinatorToken);
            if (coordinatorToken.isBlank()) {
                throw new IllegalArgumentException("coordinatorToken must not be blank.");
            }
            return this;
        }

        public Builder manifestDirectory(Path manifestDirectory) {
            this.manifestDirectory = Objects.requireNonNull(manifestDirectory);
            return this;
        }

        public Builder operationTimeout(Duration operationTimeout) {
            this.operationTimeout = Objects.requireNonNull(operationTimeout);
            if (operationTimeout.isNegative() || operationTimeout.isZero()) {
                throw new IllegalArgumentException("operationTimeout must be positive.");
            }
            return this;
        }

        public Builder shutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = Objects.requireNonNull(shutdownTimeout);
            if (shutdownTimeout.isNegative() || shutdownTimeout.isZero()) {
                throw new IllegalArgumentException("shutdownTimeout must be positive.");
            }
            return this;
        }

        public Builder maximumPoolSize(int maximumPoolSize) {
            if (maximumPoolSize < 1) {
                throw new IllegalArgumentException("maximumPoolSize must be at least 1.");
            }
            this.maximumPoolSize = maximumPoolSize;
            return this;
        }

        public Builder requestThreads(int requestThreads) {
            if (requestThreads < 1) {
                throw new IllegalArgumentException("requestThreads must be at least 1.");
            }
            this.requestThreads = requestThreads;
            return this;
        }

        public PostgreSqlCoordinator start() throws IOException {
            if (baselineSql == null || baselineSql.isBlank()) {
                throw new IllegalArgumentException("baselineSql must be configured before start().");
            }
            return new PostgreSqlCoordinator(this);
        }
    }

    static final class JsonParser {
        private JsonParser() {
        }

        static Map<String, String> object(String json) {
            Map<String, String> result = new LinkedHashMap<>();
            String body = json.trim();
            if (!body.startsWith("{") || !body.endsWith("}")) {
                throw new CoordinatorException("Request body must be a JSON object.");
            }
            String content = body.substring(1, body.length() - 1).trim();
            if (content.isEmpty()) {
                return result;
            }
            for (String entry : content.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")) {
                String[] pair = entry.split(":", 2);
                if (pair.length != 2) {
                    throw new CoordinatorException("Malformed JSON request.");
                }
                String key = unquote(pair[0].trim());
                String value = unquote(pair[1].trim());
                result.put(key, value);
            }
            return result;
        }

        private static String unquote(String value) {
            if (value.startsWith("\"") && value.endsWith("\"")) {
                return value.substring(1, value.length() - 1)
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .replace("\\n", "\n");
            }
            return value;
        }
    }
}
