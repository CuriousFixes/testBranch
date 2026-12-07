import jdk.jfr.consumer.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Java 21 source launcher. Export only a fixed typed phase schema; never event messages or payloads. */
class ExportPhaseRecording {
    static final String EVENT = "io.curiousfixes.testbranch.InfrastructurePhase";
    static final Set<String> PHASES = Set.of("CLIENT_ACQUIRE", "CLIENT_RELEASE", "CLIENT_INSPECT", "SERVER_ACQUIRE",
            "SERVER_QUEUE_ARRIVAL", "SERVER_QUEUE", "SERVER_POSTGRES", "SERVER_KAFKA", "SERVER_REDIS", "SERVER_MANIFEST",
            "SERVER_RESPONSE", "POSTGRES_SOCKET_CONNECT", "POSTGRES_INCARNATION_INSPECT", "POSTGRES_JDBC_CONNECT",
            "POSTGRES_SERVER_IDENTITY", "POSTGRES_DATABASE_CLONE", "POSTGRES_HIKARI_INIT");
    static final Set<String> FORBIDDEN = Set.of("jdk.InitialEnvironmentVariable", "jdk.InitialSystemProperty", "jdk.SystemProcess",
            "jdk.JavaExceptionThrow", "jdk.JavaErrorThrow");
    static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }
    static String quoted(String value) {
        // All strings reaching here have already passed a restrictive identifier grammar.
        return '"' + value + '"';
    }
    public static void main(String[] args) throws Exception {
        require(args.length == 2, "Usage: java ExportPhaseRecording.java input.jfr output.json");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        require(Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.size(input) > 0 && Files.size(input) <= 67108864,
                "Missing, linked or oversized recording");
        require(!Files.exists(output, LinkOption.NOFOLLOW_LINKS), "Preserve the previous export");
        int total = 0, inspected = 0;
        Path temporary = Files.createTempFile(output.toAbsolutePath().getParent(), ".phase-export-", ".tmp");
        try {
            try (var recording = new RecordingFile(input); var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                writer.write("{\"schemaVersion\":1,\"durationClock\":\"JFR monotonic\",\"events\":[");
                while (recording.hasMoreEvents()) {
                    require(++inspected <= 200000, "Recording event guard exceeded");
                    var event = recording.readEvent(); String name = event.getEventType().getName();
                    require(!FORBIDDEN.contains(name), "Sensitive event type present; do not export this recording");
                    require(!name.equals("jdk.DataLoss"), "Recording data loss prevents complete phase evidence");
                    if (!name.equals(EVENT)) continue;
                    require(++total <= 100000, "Phase event guard exceeded");
                    String trace = event.getString("traceId"), phase = event.getString("phase"), outcome = event.getString("outcome"), type = event.getString("exceptionType");
                    require(trace != null && trace.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"), "Invalid trace identity");
                    require(PHASES.contains(phase), "Unknown phase");
                    require(Set.of("completed", "failed", "client_deadline", "incomplete").contains(outcome), "Invalid phase outcome");
                    require(type != null && type.length() <= 256 && (type.isEmpty() || type.matches("[a-zA-Z_$][a-zA-Z0-9_$]*(\\.[a-zA-Z_$][a-zA-Z0-9_$]*)*")), "Invalid exception type");
                    long pid = event.getLong("processId"), nanos = event.getDuration().toNanos();
                    int status = event.getInt("httpStatus");
                    require(pid > 0 && nanos >= 0 && (status == 0 || status >= 100 && status <= 599), "Invalid phase numbers");
                    require(event.getStackTrace() == null, "Unexpected stack payload");
                    long epochNanos = Math.addExact(Math.multiplyExact(event.getStartTime().getEpochSecond(), 1000000000L), event.getStartTime().getNano());
                    if (total > 1) writer.write(',');
                    writer.write("{\"traceId\":" + quoted(trace) + ",\"phase\":" + quoted(phase) + ",\"processId\":" + pid
                            + ",\"startEpochNanos\":" + epochNanos + ",\"durationNanos\":" + nanos + ",\"outcome\":" + quoted(outcome)
                            + ",\"exceptionType\":" + quoted(type) + ",\"httpStatus\":" + status + '}');
                }
                require(total > 0, "No TestBranch phase events executed");
                writer.write("],\"eventCount\":" + total + ",\"recordingSha256\":"
                        + quoted(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(input)))) + "}\n");
            }
            require(Files.size(temporary) <= 67108864, "Export byte guard exceeded");
            Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE);
            System.out.println("Validated typed phase export: " + total + " events");
        } finally { Files.deleteIfExists(temporary); }
    }
}
