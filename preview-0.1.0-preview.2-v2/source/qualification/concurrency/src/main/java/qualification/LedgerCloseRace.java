package qualification;

import io.curiousfixes.testbranch.core.WorkerEnvironment;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.III_Result;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@JCStressTest
@Outcome(id = "1, 1, 1", expect = Expect.ACCEPTABLE, desc = "Both resources released exactly once, closed visible.")
@Outcome(expect = Expect.FORBIDDEN, desc = "Repeated cleanup, stale state or exception.")
@State
public class LedgerCloseRace {
    private final AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
    private final WorkerEnvironment environment;
    public LedgerCloseRace() {
        try { environment = WorkerEnvironment.acquire(List.of(() -> () -> first.incrementAndGet(), () -> () -> second.incrementAndGet())); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    private void close() {
        try { environment.close(); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    @Actor public void closeA() { close(); }
    @Actor public void closeB() { close(); }
    @Arbiter public void inspect(III_Result result) {
        result.r1 = first.get(); result.r2 = second.get(); result.r3 = environment.isClosed() ? 1 : 0;
    }
}
