package qualification;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.curiousfixes.testbranch.core.*;
import io.curiousfixes.testbranch.postgres.*;
import io.curiousfixes.testbranch.kafka.*;
import io.curiousfixes.testbranch.redis.*;
import org.testcontainers.DockerClientFactory;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Direct-provider concurrency experiment; does not change coordinator provisioning. */
public final class ProvisioningProbe {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SQL = "CREATE TABLE provision_record(id integer PRIMARY KEY,value text NOT NULL);"
            + "INSERT INTO provision_record SELECT n,repeat('seed',25) FROM generate_series(1,1000) n;";
    private record Receipt(int worker, WorkerEnvironment environment, Map<String,Long> times) { }
    private static <T extends AutoCloseable> T remember(T manager, Set<String> owned) {
        if(manager instanceof PostgreSqlTestBranch pg)owned.add(pg.containerId());
        if(manager instanceof KafkaTestBranch kafka)owned.add(kafka.containerId());
        return manager;
    }
    private static AutoCloseable timed(String provider, Map<String,Long> times, ResourceProvider action) throws Exception {
        long start=System.nanoTime();try{return action.acquire();}finally{times.put(provider,System.nanoTime()-start);}
    }
    private static Receipt acquire(int worker, PostgreSqlTestBranch pg, KafkaTestBranch kafka, RedisTestBranch redis) throws Exception {
        Map<String,Long> times=new LinkedHashMap<>();String name="provision-"+worker+"-"+UUID.randomUUID();
        long start=System.nanoTime();
        var environment=WorkerEnvironment.acquire(List.of(
                ()->timed("postgres",times,()->pg.acquire(name)),
                ()->timed("kafka",times,()->kafka.acquire(name,"records")),
                ()->timed("redis",times,()->redis.acquire(name))));
        times.put("total",System.nanoTime()-start);
        return new Receipt(worker,environment,times);
    }
    public static void main(String[] args) throws Exception {
        Path directory=Path.of(args.length>0?args[0]:".audit/provisioning");
        int trials=args.length>1?Integer.parseInt(args[1]):3;
        String counts=args.length>2?args[2]:"1,2,4,8";
        if(trials<3||trials>10)throw new IllegalArgumentException("Use 3..10 repetitions");
        Files.createDirectories(directory);
        if(Files.exists(directory.resolve("summary.json")))throw new IllegalArgumentException("Preserve prior attempts; use a new output directory");
        List<Map<String,Object>> cases=new ArrayList<>();
        try(var workersCsv=Files.newBufferedWriter(directory.resolve("workers.csv"))) {
            workersCsv.write("workers,trial,concurrency,worker,postgres_ms,kafka_ms,redis_ms,acquire_ms,cleanup_ms\n");
            for(String count:counts.split(",")) {
                int workers=Integer.parseInt(count);if(workers<1||workers>8)throw new IllegalArgumentException("Use 1..8 workers");
                for(int trial=1;trial<=trials;trial++) {
                    List<Integer> order=new ArrayList<>(List.of(1,2));Collections.shuffle(order,new Random(7100L+workers*31L+trial));
                    for(int concurrency:order) {
                        Set<String> owned=ConcurrentHashMap.newKeySet();var row=new LinkedHashMap<String,Object>();
                        row.put("workers",workers);row.put("trial",trial);row.put("concurrency",concurrency);row.put("status","INCOMPLETE");row.put("phase","headroom-guard");cases.add(row);
                        try {
                            long free=((com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize();
                            row.put("hostFreeBytesBefore",free);require(free>1536L*1024*1024,"Insufficient measured host headroom");
                            long beforeClose;row.put("phase","infrastructure-start");
                            try(var pg=remember(PostgreSqlTestBranch.builder().maximumPoolSize(2).start(),owned);
                                var kafka=remember(KafkaTestBranch.builder().operationTimeout(Duration.ofSeconds(10)).start(),owned);
                                var redis=RedisTestBranch.builder().operationTimeout(Duration.ofSeconds(10)).start()) {
                                owned.add(pg.containerId());owned.add(kafka.containerId());pg.initializeBaseline(SQL);
                                row.put("phase","warmup");var warmup=acquire(-1,pg,kafka,redis);owned.add(warmup.environment.lease(2,RedisWorkerLease.class).containerId());warmup.environment.close();
                                var receipts=new ConcurrentLinkedQueue<Receipt>();var peak=new AtomicInteger();var active=new AtomicInteger();
                                Throwable primary=null;row.put("phase","measured-acquisition");long started=System.nanoTime();
                                try {
                                    try(var executor=Executors.newFixedThreadPool(concurrency)) {
                                        List<Future<?>> futures=new ArrayList<>();
                                        for(int index=0;index<workers;index++) {int worker=index;futures.add(executor.submit(()->{
                                            int inFlight=active.incrementAndGet();peak.accumulateAndGet(inFlight,Math::max);
                                            try{var receipt=acquire(worker,pg,kafka,redis);receipts.add(receipt);
                                                owned.add(receipt.environment.lease(2,RedisWorkerLease.class).containerId());return null;}
                                            finally{active.decrementAndGet();}
                                        }));}
                                        for(var future:futures)future.get(90,TimeUnit.SECONDS);
                                    }
                                    row.put("batchAcquireMillis",(System.nanoTime()-started)/1_000_000d);row.put("peakAcquisitionCalls",peak.get());
                                    require(receipts.size()==workers&&peak.get()<=concurrency,"Acquisition bound/result mismatch");
                                    row.put("phase","isolation-validation");Set<String> databases=new HashSet<>(),topics=new HashSet<>(),caches=new HashSet<>();
                                    for(var receipt:receipts) {
                                        var database=receipt.environment.lease(0,PostgreSqlWorkerLease.class);
                                        var topic=receipt.environment.lease(1,KafkaWorkerLease.class);
                                        var cache=receipt.environment.lease(2,RedisWorkerLease.class);
                                        require(databases.add(database.databaseName())&&topics.add(topic.physicalTopic("records"))&&caches.add(cache.containerId()),"Resource identity collision");
                                        try(var connection=database.dataSource().getConnection();var statement=connection.createStatement();
                                            var result=statement.executeQuery("SELECT count(*) FROM provision_record")) {require(result.next()&&result.getInt(1)==1000,"Baseline mismatch");}
                                        String value=UUID.randomUUID().toString();require(cache.connection().sync().get("same-key")==null,"Redis state leak");
                                        cache.connection().sync().set("same-key",value);require(value.equals(cache.connection().sync().get("same-key")),"Redis value mismatch");
                                    }
                                } catch(Exception|AssertionError failure){primary=failure;throw failure;}
                                finally {
                                    Exception cleanupFailure=null;row.put("phase","worker-cleanup");
                                    for(var receipt:receipts)try {
                                        long close=System.nanoTime();receipt.environment.close();receipt.times.put("cleanup",System.nanoTime()-close);
                                        require(receipt.environment.isClosed(),"Cleanup not verified");
                                        workersCsv.write(workers+","+trial+","+concurrency+","+receipt.worker+","+ms(receipt,"postgres")+","+ms(receipt,"kafka")+","+ms(receipt,"redis")+","+ms(receipt,"total")+","+ms(receipt,"cleanup")+"\n");workersCsv.flush();
                                    }catch(Exception cleanup){if(primary!=null){if(cleanup!=primary)primary.addSuppressed(cleanup);}else if(cleanupFailure==null)cleanupFailure=cleanup;else if(cleanup!=cleanupFailure)cleanupFailure.addSuppressed(cleanup);}
                                    if(cleanupFailure!=null)throw cleanupFailure;
                                }
                                require(kafka.unresolvedRequestIds().isEmpty()&&redis.unresolvedRequestIds().isEmpty(),"Unresolved provider entries");
                                row.put("workerLifecycles",receipts.size());row.put("phase","owner-cleanup");beforeClose=System.nanoTime();
                            }
                            row.put("ownerTeardownMillis",(System.nanoTime()-beforeClose)/1_000_000d);
                            for(String id:owned) {
                                try{DockerClientFactory.instance().client().inspectContainerCmd(id).exec();throw new AssertionError("Owned container survived: "+id);}
                                catch(com.github.dockerjava.api.exception.NotFoundException absent){}
                            }
                            row.put("ownedContainersVerifiedAbsent",owned.size());row.put("status","PASS");row.put("phase","complete");
                        }catch(Exception|AssertionError failure){row.put("status","FAIL");row.put("failureClass",failure.getClass().getName());row.put("ownedContainerIds",List.copyOf(owned));write(directory,cases,false);throw failure;}
                        row.put("ownedContainerIds",List.copyOf(owned));
                        write(directory,cases,false);
                    }
                }
            }
        }
        write(directory,cases,true);
    }
    private static String ms(Receipt receipt,String name){return String.format(Locale.ROOT,"%.3f",receipt.times.get(name)/1_000_000d);}
    private static void write(Path directory,List<Map<String,Object>> cases,boolean complete)throws Exception {
        JSON.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("summary.json").toFile(),Map.of("complete",complete,
                "scope","Direct provider calls; one JVM; warm prepared infrastructure; no coordinator/Spring throughput claim","cases",cases));
    }
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
