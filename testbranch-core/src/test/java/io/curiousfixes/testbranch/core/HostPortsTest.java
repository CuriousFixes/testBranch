package io.curiousfixes.testbranch.core;

import io.curiousfixes.testbranch.core.internal.HostPorts;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HostPortsTest {
    @Test void selectedRangeExcludesNativeServicesReservedPortsAndDynamicPorts() {
        var occupied = Set.of(11434, 20000, 27017, 33060);
        var exclusions = List.of(new HostPorts.Range(15000, 15100), new HostPorts.Range(49152, 65535));
        var selected = HostPorts.selectRange(occupied, exclusions, 33);
        assertTrue(selected.last() - selected.first() + 1 >= 33);
        assertTrue(selected.first() >= 10240 && selected.last() < 32768);
        for (int port : occupied) assertFalse(selected.contains(port));
        for (var excluded : exclusions) assertTrue(selected.last() < excluded.first() || selected.first() > excluded.last());
    }
    @Test void insufficientSafeSpaceFailsBeforeConfiguringAnyDockerResource() {
        assertThrows(IllegalStateException.class, () -> HostPorts.selectRange(Set.of(),
                List.of(new HostPorts.Range(10240, 32767)), 1));
        assertThrows(IllegalArgumentException.class, () -> new HostPorts.Range(40000, 20000));
    }
}
