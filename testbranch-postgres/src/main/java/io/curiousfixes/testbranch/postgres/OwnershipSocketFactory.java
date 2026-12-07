package io.curiousfixes.testbranch.postgres;

import javax.net.SocketFactory;
import java.io.IOException;
import java.net.*;
import java.util.Objects;
import java.util.Properties;
import com.github.dockerjava.api.model.ExposedPort;
import io.curiousfixes.testbranch.core.internal.InfrastructurePhase;

/** pgjdbc hook: validate an immutable Docker incarnation before sending any protocol or credentials. */
public final class OwnershipSocketFactory extends SocketFactory {
    private final String id, image, startedAt, host;
    private final String phaseTrace;
    private final int port;

    /** Invoked by pgjdbc; properties contain a nonsecret incarnation descriptor in socketFactoryArg. */
    public OwnershipSocketFactory(Properties properties) {
        String trace = properties.getProperty("testbranchPhaseTrace");
        phaseTrace = InfrastructurePhase.canonicalUuid(trace) ? trace : null;
        String[] fields = Objects.requireNonNull(properties.getProperty("socketFactoryArg"), "socketFactoryArg").split("\\|", -1);
        if (fields.length != 5 || !fields[0].matches("[a-f0-9]{64}") || !fields[1].matches("sha256:[a-f0-9]{64}")
                || fields[2].isBlank() || fields[3].isBlank()) throw new IllegalArgumentException("Invalid owned endpoint descriptor.");
        id = fields[0]; image = fields[1]; startedAt = fields[2]; host = fields[3]; port = Integer.parseInt(fields[4]);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid owned endpoint port.");
    }

    private void verify(SocketAddress endpoint) throws IOException {
        if (!(endpoint instanceof InetSocketAddress address) || address.getPort() != port
                || !(address.getHostString().equalsIgnoreCase(host)
                || Objects.equals(address.getAddress(), InetAddress.getByName(host))))
            throw invalid("requested socket differs from the issued endpoint", null);
        try {
            InfrastructurePhase.io(phaseTrace, InfrastructurePhase.Phase.POSTGRES_INCARNATION_INSPECT, () -> {
            var current = org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
            var bindings = current.getNetworkSettings().getPorts().getBindings().get(ExposedPort.tcp(5432));
            boolean matchingPort = bindings != null && java.util.Arrays.stream(bindings).anyMatch(binding ->
                    Integer.toString(port).equals(binding.getHostPortSpec()) && "127.0.0.1".equals(binding.getHostIp()));
            if (!id.equals(current.getId()) || !image.equals(current.getImageId())
                    || !Boolean.TRUE.equals(current.getState().getRunning())
                    || !startedAt.equals(current.getState().getStartedAt()) || !matchingPort)
                throw invalid("container stopped, restarted or changed its published endpoint; start a new TestBranch run", null);
            return null;
            });
        } catch (IOException mismatch) { throw mismatch; }
        catch (RuntimeException unavailable) { throw invalid("Docker ownership inspection failed; connection refused safely", unavailable); }
    }

    private IOException invalid(String reason, Throwable cause) {
        return new IOException("Owned PostgreSQL endpoint invalidated: " + reason + "; containerId=" + id
                + "; expectedStartedAt=" + startedAt + "; expectedPort=" + port, cause);
    }

    @Override public Socket createSocket() {
        return new Socket() {
            private final NegotiationCapture capture = new NegotiationCapture(observation -> {
                var details = new java.util.LinkedHashMap<>(observation);
                details.put("containerId", id); details.put("imageId", image); details.put("expectedStartedAt", startedAt);
                details.put("localSocket", String.valueOf(getLocalSocketAddress()));
                details.put("remoteSocket", String.valueOf(getRemoteSocketAddress()));
                try {
                    io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.write("postgres-negotiation",
                            new IOException("Unexpected negotiation reply observed before pgjdbc decoding"), details, java.util.List.of());
                } catch (Exception diagnostic) {
                    System.getLogger(OwnershipSocketFactory.class.getName()).log(System.Logger.Level.WARNING,
                            "Could not persist PostgreSQL negotiation evidence; cause type: {0}", diagnostic.getClass().getName());
                }
            });
            private java.io.InputStream observedInput;
            private java.io.OutputStream observedOutput;
            @Override public synchronized java.io.InputStream getInputStream() throws IOException {
                if (observedInput == null) observedInput = capture.input(super.getInputStream()); return observedInput;
            }
            @Override public synchronized java.io.OutputStream getOutputStream() throws IOException {
                if (observedOutput == null) observedOutput = capture.output(super.getOutputStream()); return observedOutput;
            }
            @Override public void connect(SocketAddress endpoint, int timeout) throws IOException {
                try {
                    InfrastructurePhase.io(phaseTrace, InfrastructurePhase.Phase.POSTGRES_SOCKET_CONNECT, () -> {
                        verify(endpoint);
                        super.connect(endpoint, timeout);
                        verify(endpoint); // Check again before pgjdbc can send its first byte.
                        return null;
                    });
                } catch (IOException failure) {
                    try { close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                    throw failure;
                }
            }
            @Override public void connect(SocketAddress endpoint) throws IOException { connect(endpoint, 0); }
        };
    }
    private Socket connected(InetSocketAddress endpoint, InetAddress local, int localPort) throws IOException {
        Socket socket = createSocket();
        try {
            if (local != null) socket.bind(new InetSocketAddress(local, localPort));
            socket.connect(endpoint); return socket;
        } catch (IOException failure) {
            try { socket.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    @Override public Socket createSocket(String host, int port) throws IOException { return connected(new InetSocketAddress(host, port), null, 0); }
    @Override public Socket createSocket(InetAddress host, int port) throws IOException { return connected(new InetSocketAddress(host, port), null, 0); }
    @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException { return connected(new InetSocketAddress(host, port), local, localPort); }
    @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException { return connected(new InetSocketAddress(host, port), local, localPort); }
}
