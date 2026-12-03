package io.curiousfixes.testbranch.core;
import net.jqwik.api.*;
import net.jqwik.api.constraints.Size;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ResourceLedgerPropertyTest {
    @Property(tries=100)
    void arbitraryCleanupFailureSubsetsRetainHandlesAndReleaseEachSuccessfulResourceOnce(
            @ForAll @Size(min=1,max=20) List<Boolean> failsInitially) throws Exception {
        int[] attempts = new int[failsInitially.size()];
        List<Integer> order = new ArrayList<>();
        List<ResourceProvider> providers = new ArrayList<>();
        for (int n=0;n<attempts.length;n++) {
            int id=n;
            providers.add(() -> () -> {
                order.add(id);
                if (++attempts[id]==1 && failsInitially.get(id)) throw new Exception("transient");
            });
        }
        var environment = WorkerEnvironment.acquire(providers);
        try { environment.close(); } catch (WorkerEnvironment.WorkerEnvironmentException expected) {
            assertSame(environment, expected.environment()); assertFalse(environment.isClosed());
        }
        List<Integer> expectedOrder = new ArrayList<>();
        for(int n=attempts.length-1;n>=0;n--) expectedOrder.add(n);
        assertEquals(expectedOrder, order);
        order.clear(); environment.close();
        expectedOrder.clear();
        for(int n=attempts.length-1;n>=0;n--) if(failsInitially.get(n)) expectedOrder.add(n);
        assertEquals(expectedOrder, order);
        for(int n=0;n<attempts.length;n++) assertEquals(failsInitially.get(n)?2:1,attempts[n]);
        assertTrue(environment.isClosed());
    }
}
