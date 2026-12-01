package io.curiousfixes.testbranch.coordinator;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

public final class CoordinatorClient implements AutoCloseable {
    private final URI baseUri;
    private final String token;
    private final HttpClient http;

    public CoordinatorClient(String baseUrl, String token) {
        this.baseUri = URI.create(baseUrl);
        this.token = token;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public RemoteWorkerLease acquire(String requestId, String workerName,
                                     long processId, long processStartMillis) throws Exception {
        String body = "{\"requestId\":\"" + requestId
                + "\",\"workerName\":\"" + workerName
                + "\",\"processId\":" + processId
                + ",\"processStartMillis\":" + processStartMillis + "}";
        HttpResponse<String> response = http.send(post("/acquire", body),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new CoordinatorException("Acquire failed: HTTP " + response.statusCode()
                    + " " + response.body());
        }
        Map<String, String> values = PostgreSqlCoordinator.JsonParser.object(response.body());
        return new RemoteWorkerLease(
                values.get("requestId"), values.get("workerName"),
                values.get("databaseName"), values.get("roleName"),
                values.get("jdbcUrl"), values.get("username"), values.get("password"),
                values.get("leaseToken"),
                Long.parseLong(values.get("processId")),
                Long.parseLong(values.get("processStartMillis")),
                Long.parseLong(values.get("generation")));
    }

    public void release(RemoteWorkerLease lease) throws Exception {
        String body = "{\"requestId\":\"" + lease.requestId()
                + "\",\"leaseToken\":\"" + lease.leaseToken() + "\"}";
        HttpResponse<String> response = http.send(post("/release", body),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new CoordinatorException("Release failed: HTTP " + response.statusCode()
                    + " " + response.body());
        }
    }

    public String inspect() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve("/inspect"))
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(10))
                .GET().build();
        HttpResponse<String> response = http.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new CoordinatorException("Inspect failed: HTTP " + response.statusCode()
                    + " " + response.body());
        }
        return response.body();
    }

    private HttpRequest post(String path, String body) {
        return HttpRequest.newBuilder(baseUri.resolve(path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }

    @Override
    public void close() {
    }
}
