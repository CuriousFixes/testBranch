package qualification;

import io.curiousfixes.testbranch.core.WorkerEnvironment;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.III_Result;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@JCStressTest
@Outcome(id = "1, 2, 1", expect = Expect.ACCEPTABLE, desc = "Only the failed resource retried; closed visible.")
@Outcome(expect = Expect.FORBIDDEN, desc = "Lost failure, repeated successful cleanup or stale closed state.")
@State
public class LedgerRetryRace {
    private final AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
    private final WorkerEnvironment environment;
    public LedgerRetryRace() {
        try { environment = WorkerEnvironment.acquire(List.of(() -> () -> first.incrementAndGet(),
                () -> () -> { if (second.incrementAndGet() == 1) throw new Exception("injected cleanup failure"); })); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    private void close() {
        try { environment.close(); }
        catch (WorkerEnvironment.WorkerEnvironmentException expected) {
            if (expected.environment() != environment) throw new AssertionError("Failure lost its owner");
        }
        catch (Exception unexpected) { throw new IllegalStateException(unexpected); }
    }
    @Actor public void closeA() { close(); }
    @Actor public void closeB() { close(); }
    @Arbiter public void inspect(III_Result result) {
        result.r1 = first.get(); result.r2 = second.get(); result.r3 = environment.isClosed() ? 1 : 0;
    }
}
