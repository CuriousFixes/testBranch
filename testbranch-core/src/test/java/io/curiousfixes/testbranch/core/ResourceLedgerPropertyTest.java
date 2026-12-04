package io.curiousfixes.testbranch.core;
import net.jqwik.api.*;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.IntRange;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ResourceLedgerPropertyTest {
    @Property(tries=200)
    void generatedOperationHistoriesMatchRetainedLedgerModel(
            @ForAll @Size(min=1,max=100) List<@IntRange(min=0,max=8) Integer> operations) throws Exception {
        boolean[] failing = new boolean[3], released = new boolean[3];
        int[] actual = new int[3], expected = new int[3];
        List<Integer> actualOrder = new ArrayList<>();
        List<ResourceProvider> providers = new ArrayList<>();
        for(int index=0;index<3;index++) {
            int id=index;
            providers.add(() -> () -> {
                actualOrder.add(id);actual[id]++;
                if(failing[id]) throw new Exception("injected provider-"+id);
            });
        }
        var environment = WorkerEnvironment.acquire(providers);
        for(int step=0;step<=operations.size();step++) {
            int operation=step==operations.size()?0:operations.get(step);
            if(step==operations.size()) Arrays.fill(failing,false);
            if(operation>=1 && operation<=3) failing[operation-1]=true;
            else if(operation>=4 && operation<=6) failing[operation-4]=false;
            else if(operation==0 || operation==8) {
                List<Integer> order = new ArrayList<>(); boolean failureExpected=false;
                for(int index=2;index>=0;index--) if(!released[index]) {
                    order.add(index);expected[index]++;
                    if(failing[index]) failureExpected=true;else released[index]=true;
                }
                actualOrder.clear(); boolean failed=false;
                try { environment.close(); }
                catch(WorkerEnvironment.WorkerEnvironmentException failure) {
                    failed=true;assertSame(environment,failure.environment());
                }
                assertEquals(failureExpected,failed);assertEquals(order,actualOrder);
            }
            assertEquals(3,environment.leaseCount());
            assertEquals(released[0] && released[1] && released[2],environment.isClosed());
            for(int index=0;index<3;index++) {
                assertEquals(expected[index],actual[index]);
                var snapshot=environment.resources().get(index);
                assertEquals(expected[index],snapshot.cleanupAttempts());
                assertEquals(released[index]?WorkerEnvironment.ResourceState.RELEASED:
                        expected[index]==0?WorkerEnvironment.ResourceState.ACTIVE:WorkerEnvironment.ResourceState.AMBIGUOUS,snapshot.state());
                assertEquals(!released[index] && expected[index]>0,snapshot.lastFailure()!=null);
            }
        }
        assertTrue(environment.isClosed());
    }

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
