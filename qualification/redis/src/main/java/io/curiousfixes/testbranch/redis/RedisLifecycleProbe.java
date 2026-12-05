package io.curiousfixes.testbranch.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.lettuce.core.*;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.protocol.ProtocolVersion;
import io.lettuce.core.resource.DefaultClientResources;
import org.testcontainers.containers.*;
import org.testcontainers.utility.DockerImageName;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.nio.file.*;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Opt-in investigation. Two concurrent startups maximum; no production retry policy. */
public final class RedisLifecycleProbe {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<Map<String,Object>> RESULTS = Collections.synchronizedList(new ArrayList<>());
    private static Path output;
    private static final AtomicInteger sequence = new AtomicInteger();
    private static final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
    private static final Set<String> OWNED = ConcurrentHashMap.newKeySet();
    private static final Map<Integer,String> PORTS = new ConcurrentHashMap<>();
    private static final Duration TIMEOUT = Duration.ofMillis(500);
    private static int expectedIterations;
    private static boolean completed;
    private static Map<String,Object> infrastructureFailure;

    private static final class Context {
        final Map<String,Object> data = new LinkedHashMap<>();
        volatile boolean connected;
        Integer fixedPort;
        Context(String stage) { data.put("sequence", sequence.incrementAndGet()); data.put("stage", stage); }
    }
    private static final class ProbeContainer extends GenericContainer<ProbeContainer> {
        final Context context;
        ProbeContainer(String image, Context context) { super(image); this.context = context; }
        @Override public void start() {
            if(context.fixedPort != null) withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    new com.github.dockerjava.api.model.PortBinding(
                            com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1",context.fixedPort),
                            new com.github.dockerjava.api.model.ExposedPort(6379))));
            super.start();
            String id = getContainerId(); OWNED.add(id);
            int count = active.incrementAndGet(); peak.accumulateAndGet(count, Math::max);
            context.data.put("containerId", id); context.data.put("imageId", getContainerInfo().getImageId());
            int port = getMappedPort(6379); context.data.put("port", port);
            String previous = PORTS.put(port,id); context.data.put("reusedPort", previous != null);
            if (previous != null) context.data.put("previousContainerAtPort", previous);
            context.data.put("bindings", getContainerInfo().getHostConfig().getPortBindings().toString());
        }
        void stopOwned() {
            if (!context.connected && getContainerId() != null) diagnostics(this, context);
            String id = getContainerId();
            stop();
            if (id != null && OWNED.remove(id)) active.decrementAndGet();
        }
    }
    private static RedisTestBranch manager(AtomicReference<Context> context) {
        return RedisTestBranch.builder().operationTimeout(TIMEOUT)
                .containers(image -> new ProbeContainer(image, context.get()).withCommand("redis-server", "--loglevel", "verbose"))
                .stop(container -> ((ProbeContainer) container).stopOwned()).start();
    }
    private static void diagnostics(GenericContainer<?> container, Context context) {
        try {
            context.data.put("diagnosticContainerId",container.getContainerId());
            var inspection=container.getDockerClient().inspectContainerCmd(container.getContainerId()).exec();
            context.data.put("capturedAt", java.time.Instant.now().toString());
            context.data.put("imageId",inspection.getImageId());
            context.data.put("state",inspection.getState().getStatus());
            context.data.put("startedAt",inspection.getState().getStartedAt());
            context.data.put("finishedAt",inspection.getState().getFinishedAt());
            context.data.put("publishedPorts",io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(inspection.getNetworkSettings().getPorts().getBindings(), binding -> binding.getHostIp() + ":" + binding.getHostPortSpec()));
            context.data.put("containerExitCode",inspection.getState().getExitCodeLong());
            context.data.put("oomKilled",inspection.getState().getOOMKilled());
            String logs = container.getLogs();
            context.data.put("serverLogTail", logs.substring(Math.max(0, logs.length()-12000)));
            context.data.put("containerRunning", container.isRunning());
            if (!(container instanceof ToxiproxyContainer) && Boolean.TRUE.equals(inspection.getState().getRunning())) {
                context.data.put("serverClients", container.execInContainer("redis-cli", "INFO", "clients").getStdout());
                context.data.put("serverStats", container.execInContainer("redis-cli", "INFO", "stats").getStdout());
            }
        } catch (Exception failedDiagnostics) { context.data.put("diagnosticError", failedDiagnostics.getClass().getName()); }
    }
    private static String runId(String info) {
        return Arrays.stream(info.split("\\r?\\n")).filter(line -> line.startsWith("run_id:")).findFirst().orElseThrow().substring(7);
    }
    private static void identity(RedisWorkerLease lease, Context context) throws Exception {
        var command = lease.connection().sync();
        String remote = runId(command.info("server"));
        String inside = runId(lease.container().execInContainer("redis-cli", "INFO", "server").getStdout());
        require(remote.equals(inside), "Docker routing reached a different Redis server");
        context.data.put("redisRunId", remote);
        context.data.put("clientId", command.clientId());
        context.data.put("clientList", command.clientList());
    }
    private static synchronized void save(Context context, long start, Throwable failure) throws Exception {
        context.data.put("elapsedMillis", (System.nanoTime()-start)/1_000_000d);
        context.data.put("success", failure == null);
        if (failure != null) {
            List<String> causes = new ArrayList<>();
            for (Throwable cause=failure; cause!=null; cause=cause.getCause()) causes.add(cause.getClass().getName()+": "+cause.getMessage());
            context.data.put("causes", causes);
        }
        RESULTS.add(context.data);
        var report = new LinkedHashMap<String,Object>();
        report.put("operationTimeoutMillis",500); report.put("iterations",RESULTS.size());
        report.put("expectedIterations",expectedIterations); report.put("completed",completed);
        report.put("infrastructureFailure",infrastructureFailure);
        report.put("failed",RESULTS.stream().filter(row -> Boolean.FALSE.equals(row.get("success"))).count());
        report.put("maxConcurrentOwnedRedisContainers",peak.get()); report.put("unresolvedOwnedIds",Set.copyOf(OWNED));
        report.put("heapUsedBytes",ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        report.put("threadCount",ManagementFactory.getThreadMXBean().getThreadCount());
        report.put("results",List.copyOf(RESULTS));
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
    }
    private static void managerIterations(String stage, int iterations) throws Exception {
        AtomicReference<Context> current = new AtomicReference<>();
        Integer fixedPort = null;
        try (var branch = manager(current)) {
            for(int n=0;n<iterations;n++) {
                Context context=new Context(stage); current.set(context); long start=System.nanoTime(); Throwable failure=null;
                if(stage.equals("manager-fixed-port")) context.fixedPort=fixedPort;
                try (var lease=branch.acquire("connection-"+context.data.get("sequence"))) {
                    context.connected=true; require("PONG".equals(lease.connection().sync().ping()),"PING mismatch");
                    if(stage.equals("manager-fixed-port")) {
                        if(fixedPort==null) fixedPort=lease.port();
                        require(fixedPort==lease.port(),"Fixed-port experiment did not reuse its owned port");
                    }
                    identity(lease,context);
                    if(n%10==0) {
                        long blocked=System.nanoTime();
                        try { lease.connection().sync().blpop(0,"never-present"); throw new AssertionError("Blocking command did not time out"); }
                        catch(RedisCommandTimeoutException expected) { context.data.put("blockedCommandMillis",(System.nanoTime()-blocked)/1_000_000d); }
                    }
                } catch(Exception | AssertionError error) { failure=error; }
                context.data.put("pendingAfterIteration",branch.unresolvedRequestIds().size());
                save(context,start,failure);
            }
            require(branch.unresolvedRequestIds().isEmpty(),"Unresolved manager cleanup; retain diagnostics");
        }
    }
    private static void directIterations(RedisWorkerLease lease, DefaultClientResources resources,
                                         ProtocolVersion protocol, int count, String stage, String host, int port) throws Exception {
        for(int n=0;n<count;n++) {
            Context context=new Context(stage); long start=System.nanoTime(); Throwable failure=null;
            context.data.put("protocol",protocol.name()); context.data.put("targetHost",host);context.data.put("targetPort",port);
            context.data.put("redisContainerId",lease.containerId());
            RedisClient client=RedisClient.create(resources,RedisURI.builder().withHost(host).withPort(port).withTimeout(TIMEOUT).build());
            client.setOptions(ClientOptions.builder().protocolVersion(protocol)
                    .socketOptions(SocketOptions.builder().connectTimeout(TIMEOUT).build()).timeoutOptions(TimeoutOptions.enabled(TIMEOUT)).build());
            try(var connection=client.connect()) {
                require("PONG".equals(connection.sync().ping()),"PING mismatch");
                String expected=runId(lease.connection().sync().info("server"));
                require(expected.equals(runId(connection.sync().info("server"))),"Protocol connection reached a different server");
                context.data.put("redisRunId",expected); context.data.put("clientList",connection.sync().clientList());
            } catch(Exception | AssertionError error) { failure=error; diagnostics(lease.container(),context); }
            finally { client.shutdown(Duration.ZERO,Duration.ofSeconds(2)); }
            save(context,start,failure);
        }
    }
    private static void require(boolean value,String message) { if(!value)throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        output=Path.of(args[0]).toAbsolutePath(); Files.createDirectories(output.getParent());
        int count=args.length>1?Integer.parseInt(args[1]):100;
        require(count>=100 && count<=1000,"Use 100..1000 manager iterations");
        boolean proxyOnly=args.length>2 && args[2].equals("proxy");
        expectedIterations=proxyOnly?100:count+325;
        long started=System.nanoTime();
        if(!proxyOnly) {
        managerIterations("manager-sequential",count/2);
        try(var workers=Executors.newFixedThreadPool(2)) {
            var a=workers.submit(()->{managerIterations("manager-concurrent-a",count/4);return null;});
            var b=workers.submit(()->{managerIterations("manager-concurrent-b",count-count/2-count/4);return null;});
            a.get(10,TimeUnit.MINUTES);b.get(10,TimeUnit.MINUTES);
        }
        managerIterations("manager-fixed-port",25);
        try(var branch=RedisTestBranch.builder().start(); var lease=branch.acquire("protocol-server")) {
            peak.accumulateAndGet(1,Math::max);
            var resources=DefaultClientResources.builder().ioThreadPoolSize(2).computationThreadPoolSize(2).build();
            try {
                directIterations(lease,resources,ProtocolVersion.RESP2,100,"direct-resp2",lease.host(),lease.port());
                directIterations(lease,resources,ProtocolVersion.RESP3,100,"direct-resp3",lease.host(),lease.port());
            } finally { resources.shutdown().get(10,TimeUnit.SECONDS); }
        }
        }
        String proxyImage=System.getProperty("testbranch.qualification.toxiproxyImage");
        require(proxyImage!=null && proxyImage.matches("sha256:[a-f0-9]{64}"),"Supply exact qualified Toxiproxy image ID");
        try(Network network=Network.newNetwork();
            var proxy=new OwnedToxiproxy(DockerImageName.parse(proxyImage).asCompatibleSubstituteFor("ghcr.io/shopify/toxiproxy")).withNetwork(network);
            var branch=RedisTestBranch.builder().containers(image->new GenericContainer<>(image).withNetwork(network)).start();
            var lease=branch.acquire("fragmented-protocol")) {
            peak.accumulateAndGet(1,Math::max);
            try {
                proxy.start();var route=proxy.getProxy(lease.container(),6379);
                route.toxics().slicer("fragment-hello",ToxicDirection.DOWNSTREAM,5,100).setSizeVariation(2);
                var resources=DefaultClientResources.builder().ioThreadPoolSize(2).computationThreadPoolSize(2).build();
                try { directIterations(lease,resources,ProtocolVersion.RESP3,100,"fragmented-resp3",proxy.getHost(),route.getProxyPort()); }
                finally { resources.shutdown().get(10,TimeUnit.SECONDS); }
            } catch(Exception | AssertionError failure) {
                Context context=new Context("proxy-infrastructure");
                context.data.put("host",proxy.getHost());
                if(proxy.getContainerId()!=null) {
                    context.data.put("controlPort",proxy.getMappedPort(8474)); diagnostics(proxy,context);
                }
                var stack = new java.io.StringWriter(); failure.printStackTrace(new java.io.PrintWriter(stack));
                context.data.put("originalException",stack.toString());
                context.data.put("error",failure.toString());infrastructureFailure=context.data;
                throw failure;
            } finally {
                if(infrastructureFailure!=null) {
                    var report=new LinkedHashMap<String,Object>();
                    report.put("iterations",RESULTS.size());report.put("expectedIterations",expectedIterations);report.put("completed",false);
                    report.put("results",List.copyOf(RESULTS));report.put("infrastructureFailure",infrastructureFailure);
                    JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
                }
            }
        }
        require(OWNED.isEmpty(),"Probe-owned containers remain; retain report and handles");
        require(RESULTS.size()==expectedIterations,"Incomplete connection matrix; retain the partial report");
        completed=true;
        var finished=new LinkedHashMap<String,Object>();finished.put("completed",true);finished.put("iterations",RESULTS.size());
        finished.put("expectedIterations",expectedIterations);finished.put("failed",RESULTS.stream().filter(row->Boolean.FALSE.equals(row.get("success"))).count());
        finished.put("maxConcurrentOwnedRedisContainers",peak.get());finished.put("unresolvedOwnedIds",Set.copyOf(OWNED));
        finished.put("elapsedMillis",(System.nanoTime()-started)/1_000_000d);finished.put("results",List.copyOf(RESULTS));
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),finished);
        System.out.println("Completed "+RESULTS.size()+" connection lifecycles in "+Duration.ofNanos(System.nanoTime()-started));
        require(RESULTS.stream().allMatch(row->Boolean.TRUE.equals(row.get("success"))),"Unexpected connection failures; inspect diagnostics");
    }
}
