package io.curiousfixes.testbranch.coordinator;

import com.sun.net.httpserver.HttpServer;
import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class ClientPhaseTraceTest {
    @TempDir Path directory;
    private void exercise(int status, boolean abrupt) throws Exception {
        var nonce = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String serverCorrelation = UUID.randomUUID().toString();
        server.createContext("/inspect", exchange -> {
            nonce.set(exchange.getRequestHeaders().getFirst(InfrastructurePhase.NONCE_HEADER));
            if (abrupt) { exchange.close(); return; }
            byte[] body = (status == 200 ? "{\"leases\":[],\"closed\":false}" :
                    "{\"error\":\"cleanup_pending\",\"correlationId\":\"" + serverCorrelation + "\",\"message\":\"PRIVATE-RESPONSE-PAYLOAD\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (exchange; var output = exchange.getResponseBody()) { output.write(body); }
        });
        Path file = directory.resolve("client.jfr");
        server.start();
        try (var recording = new Recording(); var client = new CoordinatorClient("http://127.0.0.1:" + server.getAddress().getPort(), "PRIVATE-AUTHORIZATION-CAPABILITY")) {
            recording.enable(InfrastructurePhase.EVENT_NAME).withThreshold(Duration.ZERO).withoutStackTrace();
            recording.start();
            if (status == 200 && !abrupt) assertTrue(client.inspect().contains("leases"));
            else {
                var original = assertThrows(Exception.class, client::inspect);
                if (abrupt) assertInstanceOf(java.util.concurrent.ExecutionException.class, original);
                else assertTrue(original.getMessage().contains("correlationId=" + serverCorrelation));
                assertFalse(original.getMessage().contains("PRIVATE-RESPONSE-PAYLOAD"));
                assertTrue(java.util.Arrays.stream(original.getSuppressed()).anyMatch(e -> e.getMessage().startsWith("Request traceId=")));
            }
            recording.stop(); recording.dump(file);
        } finally { server.stop(0); }
        assertTrue(InfrastructurePhase.canonicalUuid(nonce.get()));
        String trace = InfrastructurePhase.requestTraceId(nonce.get());
        var events = RecordingFile.readAllEvents(file).stream().filter(event -> event.getEventType().getName().equals(InfrastructurePhase.EVENT_NAME)
                && trace.equals(event.getString("traceId")) && event.getString("phase").equals("CLIENT_INSPECT")).toList();
        assertEquals(1, events.size());
        assertEquals(abrupt ? 0 : status, events.getFirst().getInt("httpStatus"));
        assertEquals(status == 200 && !abrupt ? "completed" : "failed", events.getFirst().getString("outcome"));
        String bytes = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse(bytes.contains("PRIVATE-RESPONSE-PAYLOAD")); assertFalse(bytes.contains("PRIVATE-AUTHORIZATION-CAPABILITY"));
    }
    @Test void successfulClientRoundTripHasOpaqueCorrelatedDuration() throws Exception { exercise(200, false); }
    @Test void providerHttpErrorKeepsOriginalServerCorrelationAndOmitsResponsePayload() throws Exception { exercise(503, false); }
    @Test void abruptResponseRetainsTransportCauseAndTraceWithoutChangingExceptionType() throws Exception { exercise(200, true); }
}
