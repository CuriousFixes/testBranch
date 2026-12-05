package io.curiousfixes.testbranch.core;

import io.curiousfixes.testbranch.core.internal.HostPorts;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HostPortsTest {
    @Test void reservationsExcludeAnExistingHostServiceAndAreReleasedAfterConfiguration() throws Exception {
        try (var unrelated = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var selected = new ArrayList<Integer>();
            HostPorts.withReservedPorts(3, ports -> {
                selected.addAll(ports); assertEquals(3, new HashSet<>(ports).size());
                assertFalse(ports.contains(unrelated.getLocalPort()));
                for (int port : ports) assertThrows(java.io.IOException.class, () -> {
                    try (var conflict = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) { }
                });
            });
            for (int port : selected) try (var released = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) { }
            assertFalse(unrelated.isClosed());
        }
    }
    @Test void failingConfigurationReleasesEveryReservedSocketAndPreservesTheCause() throws Exception {
        var selected = new ArrayList<Integer>();
        var original = new IllegalStateException("configuration failed");
        assertSame(original, assertThrows(IllegalStateException.class, () -> HostPorts.withReservedPorts(2, ports -> {
            selected.addAll(ports); throw original;
        })));
        for (int port : selected) try (var released = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) { }
    }
}
