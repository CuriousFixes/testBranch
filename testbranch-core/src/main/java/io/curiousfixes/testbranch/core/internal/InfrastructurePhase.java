package io.curiousfixes.testbranch.core.internal;

import jdk.jfr.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;

/** Local opt-in JFR phase evidence. No request IDs, endpoint strings, messages or exception graphs are recorded.
 * Events use JFR's monotonic duration clock and bounded recording buffers, not a filesystem sink under a lifecycle monitor.
 */
public final class InfrastructurePhase {
    public static final String NONCE_HEADER = "X-TestBranch-Trace-Nonce";
    public static final String EVENT_NAME = "io.curiousfixes.testbranch.InfrastructurePhase";
    private static final ThreadLocal<String> CONTEXT = new ThreadLocal<>();
    private static final AtomicLong RECORDING_FAILURES = new AtomicLong();
    private static final Scope DISABLED = new Scope(null, null, false);

    public enum Phase {
        CLIENT_ACQUIRE, CLIENT_RELEASE, CLIENT_INSPECT,
        SERVER_ACQUIRE, SERVER_QUEUE_ARRIVAL, SERVER_QUEUE, SERVER_POSTGRES, SERVER_KAFKA, SERVER_REDIS,
        SERVER_MANIFEST, SERVER_RESPONSE, POSTGRES_SOCKET_CONNECT, POSTGRES_INCARNATION_INSPECT,
        POSTGRES_JDBC_CONNECT, POSTGRES_SERVER_IDENTITY, POSTGRES_DATABASE_CLONE, POSTGRES_HIKARI_INIT
    }

    public static boolean canonicalUuid(String value) {
        return value != null && value.length() == 36 && value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");
    }

    /** Derive an opaque diagnostic ID; never echo a caller-controlled nonce as public metadata. */
    public static String requestTraceId(String nonce) {
        if (!canonicalUuid(nonce)) { RECORDING_FAILURES.incrementAndGet(); return ""; }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(("TestBranch request trace v1:" + nonce).getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 15) | 64); hash[8] = (byte) ((hash[8] & 63) | 128);
            var bytes = ByteBuffer.wrap(hash);
            return new UUID(bytes.getLong(), bytes.getLong()).toString();
        } catch (Throwable unavailable) { RECORDING_FAILURES.incrementAndGet(); return ""; }
    }

    public static Scope start(String correlation, Phase phase) {
        String previous = null;
        boolean bound = false;
        try {
            var event = new PhaseEvent();
            if (!event.isEnabled()) return DISABLED;
            String selected = correlation == null ? CONTEXT.get() : correlation;
            if (selected == null) selected = UUID.randomUUID().toString();
            if (!canonicalUuid(selected) || phase == null) throw new IllegalArgumentException("Invalid phase metadata");
            event.traceId = selected; event.phase = phase.name(); event.processId = ProcessHandle.current().pid();
            previous = CONTEXT.get(); CONTEXT.set(selected); bound = true; event.begin();
            return new Scope(event, previous, true);
        } catch (Throwable unavailable) {
            RECORDING_FAILURES.incrementAndGet();
            if (bound) try { if (previous == null) CONTEXT.remove(); else CONTEXT.set(previous); }
            catch (Throwable restoreFailure) { RECORDING_FAILURES.incrementAndGet(); }
            return DISABLED;
        }
    }

    public static void moment(String correlation, Phase phase) {
        try (var scope = start(correlation, phase)) { scope.success(); }
    }

    public static <T> T measure(String correlation, Phase phase, Callable<T> operation) throws Exception {
        try (var scope = start(correlation, phase)) {
            try { T value = operation.call(); scope.success(); return value; }
            catch (Exception | Error original) { scope.failure(original); throw original; }
        }
    }

    @FunctionalInterface public interface IoOperation<T> { T call() throws java.io.IOException; }
    public static <T> T io(Phase phase, IoOperation<T> operation) throws java.io.IOException {
        return io(null, phase, operation);
    }
    public static <T> T io(String traceId, Phase phase, IoOperation<T> operation) throws java.io.IOException {
        try { return measure(traceId, phase, operation::call); }
        catch (java.io.IOException | RuntimeException original) { throw original; }
        catch (Exception impossible) { throw new java.io.IOException("Unexpected checked phase operation", impossible); }
    }
    @FunctionalInterface public interface SqlOperation<T> { T call() throws java.sql.SQLException; }
    public static <T> T sql(Phase phase, SqlOperation<T> operation) throws java.sql.SQLException {
        try (var scope = start(null, phase)) {
            try { T result = operation.call(); scope.success(); return result; }
            catch (java.sql.SQLException | RuntimeException | Error original) { scope.failure(original); throw original; }
        }
    }
    public static void noteRecordingFailure() { RECORDING_FAILURES.incrementAndGet(); }
    /** Optional opaque phase association for libraries that move connection establishment to another thread. */
    public static String currentTraceId() { return CONTEXT.get(); }
    public static long recordingFailures() { return RECORDING_FAILURES.get(); }

    public static final class Scope implements AutoCloseable {
        private final PhaseEvent event;
        private final String previous;
        private final boolean bound;
        private final long ownerThread = Thread.currentThread().threadId();
        private boolean closed;
        private Scope(PhaseEvent event, String previous, boolean bound) {
            this.event = event; this.previous = previous; this.bound = bound;
        }
        public void success() { if (event != null) event.outcome = "completed"; }
        public void httpStatus(int status) { if (event != null) event.httpStatus = status; }
        public void failure(Throwable original) {
            if (event == null) return;
            try {
                event.outcome = original instanceof java.util.concurrent.TimeoutException || original instanceof java.net.http.HttpTimeoutException
                        ? "client_deadline" : "failed";
                String type = original.getClass().getName();
                event.exceptionType = type.length() <= 256 ? type : "java.lang.Throwable";
            } catch (Throwable unavailable) { RECORDING_FAILURES.incrementAndGet(); }
        }
        @Override public void close() {
            if (event == null || closed) return;
            if (Thread.currentThread().threadId() != ownerThread) { RECORDING_FAILURES.incrementAndGet(); return; }
            closed = true;
            try { event.end(); event.commit(); }
            catch (Throwable unavailable) { RECORDING_FAILURES.incrementAndGet(); }
            finally {
                if (bound) try { if (previous == null) CONTEXT.remove(); else CONTEXT.set(previous); }
                catch (Throwable unavailable) { RECORDING_FAILURES.incrementAndGet(); }
            }
        }
    }

    @Name(EVENT_NAME) @Label("TestBranch infrastructure phase") @Category({"TestBranch", "Reliability"})
    @Enabled(false) @StackTrace(false) @Threshold("0 ns")
    public static final class PhaseEvent extends Event {
        public String traceId;
        public String phase;
        public long processId;
        public String outcome = "incomplete";
        public String exceptionType = "";
        public int httpStatus;
    }
    private InfrastructurePhase() { }
}
