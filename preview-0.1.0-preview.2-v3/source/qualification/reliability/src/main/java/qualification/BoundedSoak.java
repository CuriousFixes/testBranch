package qualification;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.curiousfixes.testbranch.coordinator.*;
import io.lettuce.core.RedisClient;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.*;
import org.testcontainers.DockerClientFactory;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in bounded mixed-provider soak. Any unexpected exception fails the attempt. */
public final class BoundedSoak {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SQL = "CREATE TABLE soak_record(id integer PRIMARY KEY, value text NOT NULL);"
            + "INSERT INTO soak_record VALUES(0,'seed');";
    private static final List<Map<String,Object>> SAMPLES = new ArrayList<>();
    private static final List<Map<String,Object>> CYCLES = new ArrayList<>();
    private static final Set<String> OWNED = new LinkedHashSet<>();
    private static Path output;
    private static int completed, acquired;
    private static String lastPhase="startup", lastRequestId="";
    private static long started;

    public static void main(String[] args) throws Exception {
        output = Path.of(args.length > 0 ? args[0] : ".audit/soak/summary.json");
        int cycles = args.length > 1 ? Integer.parseInt(args[1]) : 6;
        int pairs = args.length > 2 ? Integer.parseInt(args[2]) : 10;
        if (cycles < 1 || cycles > 12 || pairs < 1 || pairs > 50) throw new IllegalArgumentException("Use 1..12 cycles and 1..50 pairs per cycle");
        Files.createDirectories(output.toAbsolutePath().getParent());
        started = System.nanoTime();
        try {
            sample("before", 0, Set.of(), null, null);
            for (int cycle = 1; cycle <= cycles; cycle++) runCycle(cycle, pairs);
            sample("after", cycles, Set.of(), null, null);
            save(true, cycles * pairs * 2, null);
        } catch (Exception | AssertionError failure) {
            save(false, cycles * pairs * 2, failure.getClass().getName());
            throw failure;
        }
    }

    private static void runCycle(int cycle, int pairs) throws Exception {
        require(((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getFreeMemorySize() > 1_280L * 1024 * 1024, "Insufficient host headroom for another owned mixed-provider cycle");
        Set<String> infrastructure = new LinkedHashSet<>();
        long start = System.nanoTime();
        Path manifests;
        try (var owner = PostgreSqlCoordinator.builder().baselineSql(SQL).kafkaTopics("records").redis(true)
                .maximumPoolSize(2).operationTimeout(Duration.ofSeconds(10)).start();
             var client = new CoordinatorClient(owner.coordinatorUrl(), owner.testOnlyToken())) {
            manifests = owner.manifestDirectory();
            var ownership = JSON.readTree(Files.readString(manifests.resolve("owner.json")));
            infrastructure.add(ownership.get("postgresContainerId").asText());
            infrastructure.add(ownership.get("kafkaContainerId").asText());
            OWNED.addAll(infrastructure);
            for (int pair = 0; pair < pairs; pair++) {
                require(((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                        .getFreeMemorySize() > 384L * 1024 * 1024, "Host headroom guard stopped the bounded attempt");
                List<RemoteWorkerLease> leases = new ArrayList<>();
                Throwable primaryFailure=null;
                try {
                    var process = ProcessHandle.current();
                    for (int worker = 0; worker < 2; worker++) {
                        String id = UUID.randomUUID().toString();
                        String name = "soak-" + cycle + "-" + pair + "-" + worker;
                        lastPhase="acquire";lastRequestId=id;
                        var lease = client.acquire(id, name, process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
                        leases.add(lease);acquired++;
                        lastPhase="duplicate-acquire";
                        var duplicate = client.acquire(id, name, process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
                        require(lease.equals(duplicate), "Idempotent allocation changed identity");
                    }
                    require(!leases.get(0).databaseName().equals(leases.get(1).databaseName()), "Database identity collision");
                    require(!leases.get(0).environment().topics().equals(leases.get(1).environment().topics()), "Topic identity collision");
                    var diagnostic = JSON.readTree(client.inspect());
                    Set<String> active = new LinkedHashSet<>(infrastructure);
                    for (var lease : diagnostic.get("leases")) active.add(lease.get("redisContainerId").asText());
                    OWNED.addAll(active);
                    lastPhase="workload";
                    try (var workers = Executors.newFixedThreadPool(2)) {
                        List<Future<?>> results = new ArrayList<>();
                        for (var lease : leases) results.add(workers.submit(() -> { workload(lease); return null; }));
                        for (var result : results) result.get(60, TimeUnit.SECONDS);
                    }
                    if (pair == 0 || pair == pairs - 1) sample("active", cycle, active, client, ownership.get("postgresContainerId").asText());
                    for (var lease : leases) {
                        lastPhase="release";lastRequestId=lease.requestId();
                        client.release(lease);
                        lastPhase="stale-request-check";
                        try {
                            client.acquire(lease.requestId(), lease.workerName(), process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
                            throw new AssertionError("Released request was reusable");
                        } catch (CoordinatorException expected) { require(expected.getMessage().contains("409"), "Wrong stale-request response"); }
                        completed++;
                    }
                    leases.clear();
                    require(JSON.readTree(client.inspect()).get("leases").isEmpty(), "Active or cleanup-pending entries remain");
                    try (var files = Files.list(manifests)) {
                        require(files.noneMatch(file -> file.getFileName().toString().startsWith("lease-")), "Released manifest retained");
                    }
                    save(false, -1, null);
                } catch(Exception|AssertionError failure) {
                    primaryFailure=failure;
                    try { captureFailure(owner,infrastructure,cycle,pair); }
                    catch(Exception diagnostic) { if(diagnostic!=failure)failure.addSuppressed(diagnostic); }
                    throw failure;
                } finally {
                    // Preserve the original failure; cleanup retries are explicit and never turn this attempt into a pass.
                    Exception cleanupFailure=null;
                    for (var lease : leases) try { client.release(lease); }
                    catch(Exception cleanup) {
                        if(primaryFailure!=null) { if(cleanup!=primaryFailure)primaryFailure.addSuppressed(cleanup); }
                        else if(cleanupFailure==null)cleanupFailure=cleanup;
                        else if(cleanup!=cleanupFailure)cleanupFailure.addSuppressed(cleanup);
                    }
                    if(cleanupFailure!=null)throw cleanupFailure;
                }
            }
            sample("released", cycle, infrastructure, client, ownership.get("postgresContainerId").asText());
        }
        var docker = DockerClientFactory.instance().client();
        for (String id : OWNED) {
            try { docker.inspectContainerCmd(id).exec(); throw new AssertionError("Owned container survived cycle: " + id); }
            catch (com.github.dockerjava.api.exception.NotFoundException expected) { }
        }
        CYCLES.add(Map.of("cycle", cycle, "elapsedMillis", (System.nanoTime() - start) / 1_000_000,
                "completedAllocations", completed, "ownedContainersAbsent", OWNED.size()));
        sample("closed", cycle, Set.of(), null, null);
    }

    private static void captureFailure(PostgreSqlCoordinator owner, Set<String> infrastructure,
                                       int cycle, int pair) throws Exception {
        var data=new LinkedHashMap<String,Object>();
        data.put("observedAt",Instant.now().toString()); data.put("coordinatorUrl",owner.coordinatorUrl());
        data.put("cycle",cycle);data.put("pair",pair);data.put("phase",lastPhase);data.put("requestId",lastRequestId);
        // Owner and client share this diagnostic JVM. Capture blocked operations before cleanup changes their state.
        List<Map<String,Object>> threads=new ArrayList<>();
        Thread.getAllStackTraces().forEach((thread,trace)->threads.add(Map.of(
                "id",thread.threadId(),"name",thread.getName(),"state",thread.getState().name(),
                "stack",Arrays.stream(trace).limit(128).map(StackTraceElement::toString).toList())));
        data.put("javaThreads",threads);
        List<Map<String,Object>> manifests=new ArrayList<>();Set<String> containers=new LinkedHashSet<>(infrastructure);
        Set<String> allowed=Set.of("requestId","state","processId","postgresContainerId","kafkaContainerId","redisContainerId",
                "databaseName","roleName","generation","kafkaCleanupPending","redisCleanupPending");
        try(var files=Files.list(owner.manifestDirectory())) {
            for(Path path:files.filter(file->file.getFileName().toString().startsWith("lease-")&&file.toString().endsWith(".json")).toList()) {
                var original=JSON.readTree(Files.readString(path));var safe=new LinkedHashMap<String,Object>();
                for(String key:allowed)if(original.has(key))safe.put(key,JSON.treeToValue(original.get(key),Object.class));
                if(original.has("redisContainerId"))containers.add(original.get("redisContainerId").asText());
                manifests.add(safe);
            }
        }
        data.put("sanitizedManifests",manifests);
        List<Map<String,Object>> states=new ArrayList<>();
        for(String id:containers) {
            var state=new LinkedHashMap<String,Object>();state.put("containerId",id);
            try {
                var info=DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                state.put("imageId",info.getImageId());state.put("running",info.getState().getRunning());
                state.put("oomKilled",info.getState().getOOMKilled());state.put("exitCode",info.getState().getExitCodeLong());
                state.put("status",info.getState().getStatus());state.put("startedAt",info.getState().getStartedAt());
                state.put("publishedPorts",io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                        info.getNetworkSettings().getPorts().getBindings(),binding->binding.getHostIp()+":"+binding.getHostPortSpec()));
            }catch(com.github.dockerjava.api.exception.NotFoundException absent){state.put("absent",true);}
            states.add(state);
        }
        data.put("dockerStates",states);
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.resolveSibling(output.getFileName()+".failure-"+cycle+"-"+pair+".json").toFile(),data);
    }

    private static void workload(RemoteWorkerLease lease) throws Exception {
        String value = UUID.randomUUID().toString();
        try (var connection = DriverManager.getConnection(lease.jdbcUrl() + "&connectTimeout=5&socketTimeout=5", lease.username(), lease.password())) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("INSERT INTO soak_record VALUES(1,?)")) {
                statement.setString(1, value); require(statement.executeUpdate() == 1, "Insert count");
            }
            connection.commit();
            try (var statement = connection.createStatement()) { statement.executeUpdate("INSERT INTO soak_record VALUES(2,'rollback')"); }
            connection.rollback();
            try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT count(*) FROM soak_record")) {
                require(result.next() && result.getInt(1) == 2, "Database seed/transaction contamination");
            }
        }
        var environment = lease.environment();
        var redis = RedisClient.create(io.lettuce.core.RedisURI.builder().withHost(environment.redisHost())
                .withPort(environment.redisPort()).withTimeout(Duration.ofSeconds(5)).build());
        redis.setOptions(io.lettuce.core.ClientOptions.builder().socketOptions(io.lettuce.core.SocketOptions.builder()
                .connectTimeout(Duration.ofSeconds(5)).build()).build());
        try (var connection = redis.connect()) {
            require(connection.sync().get("same-key") == null, "Redis state contamination");
            connection.sync().set("same-key", value);
            require(value.equals(connection.sync().get("same-key")) && connection.sync().dbsize() == 1, "Redis value/count mismatch");
        } finally { redis.shutdown(Duration.ZERO, Duration.ofSeconds(5)); }
        String topic = environment.topics().get("records");
        var producerProperties = new Properties();
        producerProperties.put("bootstrap.servers", environment.kafkaBootstrapServers());
        producerProperties.put("key.serializer", StringSerializer.class.getName());
        producerProperties.put("value.serializer", StringSerializer.class.getName());
        producerProperties.put("transactional.id", environment.transactionalIdPrefix());
        producerProperties.put("max.block.ms", "10000"); producerProperties.put("request.timeout.ms", "5000");
        producerProperties.put("delivery.timeout.ms", "15000");
        try (var producer = new KafkaProducer<String,String>(producerProperties)) {
            producer.initTransactions(); producer.beginTransaction();
            for (int index = 0; index < 4; index++) producer.send(new ProducerRecord<>(topic, "same-key", value)).get(10, TimeUnit.SECONDS);
            producer.commitTransaction();
        }
        var consumerProperties = new Properties();
        consumerProperties.put("bootstrap.servers", environment.kafkaBootstrapServers());
        consumerProperties.put("group.id", environment.consumerGroup());
        consumerProperties.put("key.deserializer", StringDeserializer.class.getName());
        consumerProperties.put("value.deserializer", StringDeserializer.class.getName());
        consumerProperties.put("enable.auto.commit", "false"); consumerProperties.put("isolation.level", "read_committed");
        consumerProperties.put("default.api.timeout.ms", "15000"); consumerProperties.put("request.timeout.ms", "5000");
        try (var consumer = new KafkaConsumer<String,String>(consumerProperties)) {
            var partition = new TopicPartition(topic, 0);
            consumer.assign(List.of(partition)); consumer.seek(partition, 0);
            int count = 0; long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (count < 4 && System.nanoTime() < deadline) for (var record : consumer.poll(Duration.ofMillis(250))) {
                require(value.equals(record.value()), "Kafka cross-worker contamination"); count++;
            }
            require(count == 4, "Committed Kafka record count mismatch"); consumer.commitSync();
        }
    }

    private static void sample(String phase, int cycle, Set<String> containers, CoordinatorClient client,
                               String postgresContainerId) throws Exception {
        var sample = new LinkedHashMap<String,Object>();
        sample.put("phase", phase); sample.put("cycle", cycle); sample.put("elapsedMillis", (System.nanoTime()-started)/1_000_000);
        sample.put("heapUsedBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        sample.put("heapCommittedBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getCommitted());
        sample.put("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        sample.put("totalStartedThreads", ManagementFactory.getThreadMXBean().getTotalStartedThreadCount());
        sample.put("gcCollections", ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(bean -> Math.max(0,bean.getCollectionCount())).sum());
        sample.put("hostFreeMemoryBytes", ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize());
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.UnixOperatingSystemMXBean unix)
            sample.put("openFileDescriptors", unix.getOpenFileDescriptorCount());
        else sample.put("windowsProcessHandles", command("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "(Get-Process -Id " + ProcessHandle.current().pid() + ").HandleCount").trim());
        String executable = System.getProperty("os.name").startsWith("Windows") ? "jcmd.exe" : "jcmd";
        String nativeMemory = command(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                Long.toString(ProcessHandle.current().pid()), "VM.native_memory", "summary", "scale=KB");
        require(!nativeMemory.contains("not enabled"), "Run with -XX:NativeMemoryTracking=summary");
        String nativeFile = "native-" + SAMPLES.size() + ".txt";
        Files.writeString(output.resolveSibling(nativeFile), nativeMemory); sample.put("nativeMemoryReport", nativeFile);
        sample.put("ownedContainerCount", containers.size());
        if (!containers.isEmpty()) {
            var arguments = new ArrayList<>(List.of("docker", "stats", "--no-stream", "--format", "{{.ID}},{{.CPUPerc}},{{.MemUsage}},{{.PIDs}}"));
            arguments.addAll(containers); sample.put("dockerStats", command(arguments.toArray(String[]::new)).lines().toList());
        }
        if (client != null) sample.put("activeOrPendingEntries", JSON.readTree(client.inspect()).get("leases").size());
        if (postgresContainerId != null) sample.put("postgresClientConnections", postgresConnections(postgresContainerId));
        SAMPLES.add(sample);
    }

    private static Map<String,Long> postgresConnections(String ownedContainerId) throws Exception {
        String sql="SELECT count(*),count(*) FILTER (WHERE state='active'),count(*) FILTER (WHERE state='idle'),"
                +"count(*) FILTER (WHERE state='idle in transaction') FROM pg_stat_activity "
                +"WHERE backend_type='client backend' AND pid<>pg_backend_pid();";
        var docker=DockerClientFactory.instance().client();
        var exec=docker.execCreateCmd(ownedContainerId).withAttachStdout(true).withAttachStderr(true).withUser("postgres")
                .withCmd("psql","-U","postgres","-d","postgres","-At","-v","ON_ERROR_STOP=1","-c",sql).exec();
        var stdout=new java.io.ByteArrayOutputStream();
        try(var callback=new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
            @Override public void onNext(com.github.dockerjava.api.model.Frame frame) { stdout.writeBytes(frame.getPayload()); }
        }) {
            docker.execStartCmd(exec.getId()).exec(callback);
            require(callback.awaitCompletion(5,TimeUnit.SECONDS),"Owned PostgreSQL connection diagnostic timed out");
        }
        require(Long.valueOf(0).equals(docker.inspectExecCmd(exec.getId()).exec().getExitCodeLong()),
                "Owned PostgreSQL connection diagnostic failed");
        String[] counts=stdout.toString(java.nio.charset.StandardCharsets.UTF_8).trim().split("\\|",-1);
        require(counts.length==4,"Unexpected PostgreSQL connection diagnostic shape");
        var result=new LinkedHashMap<String,Long>();
        String[] names={"total","active","idle","idleInTransaction"};
        for(int index=0;index<names.length;index++) {
            long count=Long.parseLong(counts[index]);require(count>=0,"Negative connection count");result.put(names[index],count);
        }
        require(result.get("active")+result.get("idle")+result.get("idleInTransaction")<=result.get("total"),
                "Inconsistent PostgreSQL connection counts");
        return result;
    }

    static String command(String... arguments) throws Exception {
        Process process = new ProcessBuilder(arguments).redirectErrorStream(true).start();
        // Output from these bounded diagnostic commands fits well below the pipe buffer except NMT;
        // consume concurrently to avoid a full-pipe wait deadlock.
        try (var executor = Executors.newSingleThreadExecutor()) {
            var output = executor.submit(() -> new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            if (!process.waitFor(15, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IllegalStateException("Diagnostic command timed out: " + arguments[0]); }
            String result = output.get(5, TimeUnit.SECONDS);
            require(process.exitValue() == 0, "Diagnostic command failed: " + arguments[0]); return result;
        }
    }

    private static void save(boolean complete, int expected, String failure) throws Exception {
        var result = new LinkedHashMap<String,Object>();
        result.put("classification", "EXPERIMENTAL"); result.put("complete", complete);
        result.put("expectedAllocations", expected); result.put("completedAllocations", completed);
        result.put("acquiredAllocations",acquired);result.put("completedWorkerLifecycles",completed);
        result.put("lastPhase",lastPhase);result.put("lastRequestId",lastRequestId);
        result.put("elapsedMillis", (System.nanoTime()-started)/1_000_000);
        result.put("platform", System.getProperty("os.name")); result.put("javaVersion", System.getProperty("java.version"));
        result.put("availableProcessors", Runtime.getRuntime().availableProcessors()); result.put("failureClass", failure);
        result.put("cycles", CYCLES); result.put("samples", SAMPLES);
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), result);
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
