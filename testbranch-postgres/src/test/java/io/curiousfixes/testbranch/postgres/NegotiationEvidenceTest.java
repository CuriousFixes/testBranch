package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;
import javax.net.SocketFactory;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

public class NegotiationEvidenceTest {
    private static volatile NegotiationCapture observed;
    public static final class ObservedSocketFactory extends SocketFactory {
        public ObservedSocketFactory() { }
        @Override public Socket createSocket() {
            return new Socket() {
                private final NegotiationCapture capture = new NegotiationCapture(value -> { });
                @Override public InputStream getInputStream() throws IOException { observed = capture; return capture.input(super.getInputStream()); }
                @Override public OutputStream getOutputStream() throws IOException { return capture.output(super.getOutputStream()); }
            };
        }
        @Override public Socket createSocket(String host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(InetAddress host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }
    }

    @Test void actualSslReplyAndOriginalDriverExceptionArePreservedWithoutChangingDecoding() throws Exception {
        for (int response : new int[]{5, 'X'}) {
            observed = null;
            try (var endpoint = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                 var workers = Executors.newSingleThreadExecutor()) {
                endpoint.setSoTimeout(5000);
                var peer = workers.submit(() -> {
                    try (var socket = endpoint.accept()) {
                        socket.setSoTimeout(5000);
                        assertArrayEquals(new byte[]{0, 0, 0, 8, 4, (byte)210, 22, 47}, socket.getInputStream().readNBytes(8));
                        socket.getOutputStream().write(response); socket.getOutputStream().flush();
                        return socket.getRemoteSocketAddress().toString();
                    }
                });
                var properties = new Properties();
                properties.setProperty("user", "fixture"); properties.setProperty("password", "fixture-secret");
                properties.setProperty("gssEncMode", "disable"); properties.setProperty("connectTimeout", "2");
                properties.setProperty("socketTimeout", "2"); properties.setProperty("socketFactory", ObservedSocketFactory.class.getName());
                var original = assertThrows(SQLException.class, () -> DriverManager.getConnection(
                        "jdbc:postgresql://127.0.0.1:" + endpoint.getLocalPort() + "/fixture", properties));
                assertEquals("08P01", original.getSQLState());
                assertTrue(original.getMessage().contains("An error occurred while setting up the SSL connection"));
                assertEquals(Integer.toString(response), observed.snapshot().get("SSLRequest.responseByte"));
                var details = new LinkedHashMap<>(observed.snapshot());
                details.put("fixtureServerPort", Integer.toString(endpoint.getLocalPort()));
                details.put("fixtureClientSocket", peer.get(5, TimeUnit.SECONDS));
                Path path = io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("postgres-negative-control", original,
                        details, List.of("fixture-secret"));
                var report = new Properties(); try (var reader = Files.newBufferedReader(path)) { report.load(reader); }
                assertEquals(Integer.toString(response), report.getProperty("SSLRequest.responseByte"));
                String payload = Files.readString(path.getParent().resolve(report.getProperty("exceptionFile")));
                assertTrue(payload.contains("org.postgresql.util.PSQLException"));
                assertEquals("[08P01]", report.getProperty("sqlStates"));
                assertFalse(payload.contains("fixture-secret"));
            }
        }
    }
}
