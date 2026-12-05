package io.curiousfixes.testbranch.core.internal;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.function.Consumer;

/** Select ports through the local host OS, rather than a Docker VM's independent port allocator. */
public final class HostPorts {
    public static void withReservedPorts(int count, Consumer<List<Integer>> configure) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Reserve 1..64 TCP ports.");
        try (var reservation = new Reservation(count)) { configure.accept(reservation.ports()); }
        catch (IOException failure) { throw new UncheckedIOException("Could not reserve or release host loopback ports.", failure); }
    }
    private static final class Reservation implements AutoCloseable {
        private final List<ServerSocket> sockets = new ArrayList<>();
        Reservation(int count) throws IOException {
            try {
                for (int n = 0; n < count; n++) {
                    var socket = new ServerSocket(); sockets.add(socket);
                    socket.setReuseAddress(false);
                    socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
                }
            } catch (IOException failure) {
                try { close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        List<Integer> ports() { return sockets.stream().map(ServerSocket::getLocalPort).toList(); }
        @Override public void close() throws IOException {
            IOException first = null;
            for (int n = sockets.size() - 1; n >= 0; n--) try { sockets.get(n).close(); }
            catch (IOException failure) { if (first == null) first = failure; else first.addSuppressed(failure); }
            if (first != null) throw first;
        }
    }
    private HostPorts() { }
}
