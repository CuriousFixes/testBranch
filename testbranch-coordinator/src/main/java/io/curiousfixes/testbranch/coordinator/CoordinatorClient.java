package io.curiousfixes.testbranch.coordinator;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;

public final class CoordinatorClient implements AutoCloseable {
    private final URI base;
    private final String token;
    private final HttpClient http;
    public static CoordinatorClient fromDiscovery(java.nio.file.Path path) throws Exception {
        byte[] bytes;
        try (var input = java.nio.file.Files.newInputStream(path)) { bytes = input.readNBytes(16_385); }
        if (bytes.length > 16_384) throw new CoordinatorException("Discovery file exceeds limit.");
        var discovery = Protocol.decode(bytes, Protocol.Discovery.class);
        return new CoordinatorClient(discovery.url(), discovery.token());
    }
    public CoordinatorClient(String baseUrl, String token) {
        base = URI.create(baseUrl); this.token = Objects.requireNonNull(token);
        try {
            if (!"http".equals(base.getScheme()) || base.getHost() == null
                    || !InetAddress.getByName(base.getHost()).isLoopbackAddress()
                    || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null)
                throw new IllegalArgumentException("Coordinator URL must use HTTP loopback.");
        } catch (UnknownHostException e) { throw new IllegalArgumentException("Invalid coordinator host.", e); }
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }
    public RemoteWorkerLease acquire(String id, String worker, long pid, long start) throws Exception {
        return acquire(id, worker, pid, start, null);
    }
    public RemoteWorkerLease acquire(String id, String worker, long pid, long start, String baselineSha256) throws Exception {
        PostgreSqlCoordinator.validateId(id);
        if (baselineSha256 != null && !baselineSha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid baseline fingerprint.");
        return Protocol.decode(send("/acquire", Protocol.encode(new Protocol.Acquire(id, worker, pid, start, baselineSha256))), RemoteWorkerLease.class);
    }
    public void release(RemoteWorkerLease lease) throws Exception {
        send("/release", Protocol.encode(new Protocol.Release(lease.requestId(), lease.leaseToken())));
    }
    public String inspect() throws Exception { return new String(send("/inspect", null), StandardCharsets.UTF_8); }
    /** Explicitly opt into changing diagnostic counters; inspect() retains its ownership-only contract. */
    public String diagnostics() throws Exception { return new String(send("/inspect?diagnostics", null), StandardCharsets.UTF_8); }
    private byte[] send(String path, String body) throws Exception {
        String nonce = java.util.UUID.randomUUID().toString();
        String traceId = InfrastructurePhase.requestTraceId(nonce);
        var phase = path.equals("/acquire") ? InfrastructurePhase.Phase.CLIENT_ACQUIRE
                : path.equals("/release") ? InfrastructurePhase.Phase.CLIENT_RELEASE : InfrastructurePhase.Phase.CLIENT_INSPECT;
        try (var scope = InfrastructurePhase.start(traceId, phase)) {
            try { byte[] result = sendTraced(path, body, nonce, scope); scope.success(); return result; }
            catch (Exception | Error original) {
                Throwable selected = original;
                if (original.getClass() == java.util.concurrent.ExecutionException.class
                        && original.getCause() instanceof java.net.http.HttpTimeoutException) selected = original.getCause();
                scope.failure(selected);
                if (original instanceof Exception && !traceId.isEmpty()) try {
                    original.addSuppressed(new CoordinatorException("Request traceId=" + traceId));
                } catch (Throwable unavailable) { InfrastructurePhase.noteRecordingFailure(); }
                throw original;
            }
        }
    }
    private byte[] sendTraced(String path, String body, String nonce, InfrastructurePhase.Scope scope) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).header("Authorization", "Bearer " + token)
                .header(InfrastructurePhase.NONCE_HEADER, nonce)
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(30));
        if (body == null) request.GET(); else request.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        var pending = http.sendAsync(request.build(), info -> new BoundedBodySubscriber());
        HttpResponse<byte[]> response;
        try { response = pending.get(30, java.util.concurrent.TimeUnit.SECONDS); }
        catch (java.util.concurrent.TimeoutException | InterruptedException e) {
            pending.cancel(true);
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw e;
        }
        scope.httpStatus(response.statusCode());
        byte[] bytes = response.body();
        if (response.statusCode() != 200) {
            String correlation = "";
            try {
                var error = Protocol.decode(bytes, java.util.Map.class);
                Object id = error.get("correlationId");
                if (id instanceof String value && value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
                    correlation = "; correlationId=" + value;
            } catch (java.io.IOException malformedError) { /* HTTP status remains actionable; never echo an untrusted body. */ }
            throw new CoordinatorException("Coordinator request failed: HTTP " + response.statusCode() + correlation);
        }
        return bytes;
    }
    @Override public void close() {
        http.shutdown();
        try { if (!http.awaitTermination(Duration.ofSeconds(2))) http.shutdownNow(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); http.shutdownNow(); }
    }
}
