package qualification;

import io.curiousfixes.testbranch.postgres.*;
import io.curiousfixes.testbranch.kafka.*;
import io.curiousfixes.testbranch.redis.*;
import org.testcontainers.containers.*;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.*;
import org.apache.kafka.common.serialization.*;
import io.lettuce.core.*;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;

/** Opt-in actual Maven-fork comparison. Preallocation is deliberate; this does not benchmark coordinator acquisition. */
public final class ForkScaleBenchmark {
    private static int records, messages, migrationCount;
    private static Path migrations;
    private static String size;
    enum Strategy { SEQUENTIAL, DUPLICATED, MANUAL_SHARED, TESTBRANCH }
    private static DockerImageName postgresImage, kafkaImage;
    private static String redisImage;
    public static void main(String[] args) throws Exception {
        // All worker contexts share this JVM's backend; configure it once rather than racing Boot reinitialization.
        System.setProperty("org.springframework.boot.logging.LoggingSystem", "none");
        Path output = Path.of(args.length > 0 ? args[0] : ".audit/scale/results.csv");
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        int workers = args.length > 2 ? Integer.parseInt(args[2]) : 2;
        forkProject = Path.of(System.getProperty("benchmark.project")).toAbsolutePath();
        benchmarkOutput = output.toAbsolutePath();
        boolean measureResources = args.length > 3 && Boolean.parseBoolean(args[3]);
        size = args.length > 4 ? args[4].toUpperCase(Locale.ROOT) : "SMALL";
        boolean smoke = args.length > 5 && args[5].equals("smoke");
        if ((!smoke && trials < 3) || trials < 1 || workers < 1 || workers > 8)
            throw new IllegalArgumentException("Use >=3 independent trials and 1..8 workers (smoke explicitly permits one trial).");
        switch(size) {
            case "SMALL" -> { records=10; messages=4; migrationCount=5; }
            case "MEDIUM" -> { records=100; messages=40; migrationCount=25; }
            case "LARGE" -> { records=1000; messages=400; migrationCount=100; }
            default -> throw new IllegalArgumentException("Unknown suite size: " + size);
        }
        if(Files.exists(output))throw new IllegalArgumentException("Use a new output path to preserve prior measurements");
        Files.createDirectories(output.toAbsolutePath().getParent());
        migrations = output.resolveSibling(output.getFileName()+".migrations").toAbsolutePath();
        Files.createDirectories(migrations);
        Files.writeString(migrations.resolve("V1__records.sql"), "CREATE TABLE benchmark_record(id int PRIMARY KEY,value text NOT NULL);INSERT INTO benchmark_record VALUES(0,'seed');");
        Files.writeString(migrations.resolve("V2__migration_payload.sql"), "CREATE TABLE migration_payload(id integer PRIMARY KEY,value text NOT NULL);INSERT INTO migration_payload SELECT n,'seed-'||n FROM generate_series(1,100) n;");
        for(int version=3;version<=migrationCount;version++) Files.writeString(migrations.resolve("V"+version+"__evolve_payload.sql"),
                "ALTER TABLE migration_payload ADD COLUMN field_"+version+" text;"+(version%5==0?"CREATE INDEX migration_payload_"+version+" ON migration_payload(field_"+version+");":""));
        long free=((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize();
        long required=(workers+2L)*1024*1024*1024 + workers*384L*1024*1024 + 512L*1024*1024;
        Properties environment=new Properties();environment.setProperty("hostFreeBytesAtGuard",Long.toString(free));
        environment.setProperty("requiredHeadroomBytes",Long.toString(required));environment.setProperty("processors",Integer.toString(Runtime.getRuntime().availableProcessors()));
        environment.setProperty("suiteSize",size);environment.setProperty("migrationCount",Integer.toString(migrationCount));environment.setProperty("smoke",Boolean.toString(smoke));
        environment.setProperty("logging", "fixed Logback configuration; Boot logging-system reinitialization disabled");
        try(var stream=Files.newOutputStream(output.resolveSibling(output.getFileName()+".environment.properties"))){environment.store(stream,"Qualification bounds; no credentials");}
        if(free<required)throw new IllegalStateException("Insufficient measured host headroom for duplicated infrastructure: required "+required+", available "+free);
        long dockerCapacity=org.testcontainers.DockerClientFactory.instance().client().infoCmd().exec().getMemTotal();
        environment.setProperty("dockerCapacityBytes",Long.toString(dockerCapacity));
        try(var stream=Files.newOutputStream(output.resolveSibling(output.getFileName()+".environment.properties"))){environment.store(stream,"Qualification bounds; no credentials");}
        if(dockerCapacity<required)throw new IllegalStateException("Insufficient Docker engine capacity for conservative duplicated-worker bound");
        var preparedIds=new ArrayList<String>();var preparedVolumes=new LinkedHashSet<String>();
        String preparedDaemon=org.testcontainers.DockerClientFactory.instance().client().infoCmd().exec().getId();
        try (var pg = PostgreSqlTestBranch.builder().start(); var kafka = KafkaTestBranch.builder().start();
             var redis = RedisTestBranch.builder().start(); var cache = redis.acquire("benchmark-image-preparation")) {
            var docker = org.testcontainers.DockerClientFactory.instance().client();
            preparedIds.addAll(List.of(pg.containerId(),kafka.containerId(),cache.containerId()));
            for(String id:preparedIds)for(var mount:docker.inspectContainerCmd(id).exec().getMounts())if(mount.getName()!=null)preparedVolumes.add(mount.getName());
            Files.writeString(output.resolveSibling(output.getFileName()+".preparation-ownership.properties"),"daemonId="+preparedDaemon+"\ncontainers="+String.join(",",preparedIds)+"\nvolumes="+String.join(",",preparedVolumes)+"\n");
            postgresImage = DockerImageName.parse(docker.inspectContainerCmd(pg.containerId()).exec().getImageId()).asCompatibleSubstituteFor("postgres");
            kafkaImage = DockerImageName.parse(docker.inspectContainerCmd(kafka.containerId()).exec().getImageId()).asCompatibleSubstituteFor("apache/kafka");
            redisImage = docker.inspectContainerCmd(cache.containerId()).exec().getImageId();
            Properties images = new Properties();
            images.setProperty("postgres",postgresImage.asCanonicalNameString());images.setProperty("kafka",kafkaImage.asCanonicalNameString());images.setProperty("redis",redisImage);
            try(var metadata=Files.newOutputStream(output.resolveSibling(output.getFileName()+".images.properties"))){images.store(metadata,"Exact same generated images for all strategies");}
        }
        var preparedDocker=org.testcontainers.DockerClientFactory.instance().client();
        require(preparedDaemon.equals(preparedDocker.infoCmd().exec().getId()),"Docker daemon changed during preparation");
        for(String id:preparedIds)try{preparedDocker.inspectContainerCmd(id).exec();throw new IllegalStateException("Preparation container survived: "+id);}catch(com.github.dockerjava.api.exception.NotFoundException absent){}
        for(String volume:preparedVolumes)try{preparedDocker.inspectVolumeCmd(volume).exec();throw new IllegalStateException("Preparation volume survived: "+volume);}catch(com.github.dockerjava.api.exception.NotFoundException absent){}
        // All strategies receive a JVM/class-loading warmup; infrastructure is independently constructed per trial.
        for (Strategy strategy : Strategy.values()) {
            require(((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize()>=required,"Host headroom below the bound before warmup");
            try (var owner = new Harness(strategy, workers, ConcurrentHashMap.newKeySet())) { exercise(owner, workers); }
        }
        try (var csv = Files.newBufferedWriter(output)) {
            csv.write("measurement,mode,size,strategy,trial,workers,provision_ms,workload_ms,cleanup_ms,total_ms,jvm_cpu_ms,max_observed_container_cpu_percent,max_observed_container_memory_bytes,peak_owned_containers,stats_samples,observer_overhead_ms,status,failure_phase,failure_class,owned_leaks,fork_run\n");
            for (boolean warm : new boolean[]{false}) for (int trial=1;trial<=trials;trial++) {
                List<Strategy> order = new ArrayList<>(List.of(Strategy.values()));
                Collections.shuffle(order,new Random(4300L+trial+workers*101L+size.hashCode()));
                for (Strategy strategy : order) {
                    long trialFree=((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize();
                    if(trialFree<required)throw new IllegalStateException("Host headroom fell below the conservative bound before a new owner");
                    Set<String> ids=ConcurrentHashMap.newKeySet(); Harness owner=null; List<Worker> leases=new ArrayList<>();
                    if(warm) {
                        try { owner=new Harness(strategy,workers,ids);exercise(owner,workers); }
                        catch(Exception|AssertionError failure) {
                            if(owner!=null)try{owner.close();}catch(Exception cleanup){failure.addSuppressed(cleanup);}
                            int unresolved=0;for(String id:ids)try{org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();unresolved++;}
                                catch(com.github.dockerjava.api.exception.NotFoundException absent){}
                            csv.write(String.join(",",smoke?"smoke":measureResources?"resources":"timing","warm-infrastructure",size,strategy.name(),Integer.toString(trial),Integer.toString(workers),
                                    "NA","NA","NA","NA","NA","NA","NA",Integer.toString(ids.size()),"0","NA","FAIL","warmup",failure.getClass().getName(),Integer.toString(unresolved),Objects.toString(lastForkRun,""))+"\n");
                            csv.flush();throw new IllegalStateException("Unmeasured warmup failed; cleanup attempted and failure row retained",failure);
                        }
                    }
                    long cpuStart=cpu(),start=System.nanoTime(),provisioned=start,workStarted=start,worked=start,cleanupStart=start,done=start,observer=0,cpuDone=cpuStart;
                    Throwable problem=null; int leaks=0;
                    try(Metrics metrics=new Metrics(ids,measureResources,output.resolveSibling(output.getFileName()+"."+(warm?"warm":"fresh")+"."+strategy+"."+trial+".docker.csv"))) {
                        try {
                            if(!warm) owner=new Harness(strategy,workers,ids);
                            for(int n=0;n<workers;n++)leases.add(owner.acquire(n));
                            metrics.peakCount=Math.max(metrics.peakCount,ids.size()); provisioned=System.nanoTime();metrics.sample();
                            workStarted=System.nanoTime();work(strategy,leases);worked=System.nanoTime();metrics.sample();metrics.close();cleanupStart=System.nanoTime();
                            observer=(workStarted-provisioned)+(cleanupStart-worked);
                        } catch(Exception|AssertionError failure){problem=failure;cleanupStart=System.nanoTime();}
                        finally {
                            try{metrics.close();}catch(RuntimeException cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                            for(int index=leases.size()-1;index>=0;index--)try{leases.get(index).close();}catch(Exception cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                            if(!warm && owner!=null)try{owner.close();}catch(Exception cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                            done=System.nanoTime();cpuDone=cpu();
                            // End-to-end warm timing excludes owner shutdown; still verify destruction for every independent trial.
                            if(warm && owner!=null)try{owner.close();}catch(Exception cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                            for(String id:ids)try{org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();leaks++;}
                                catch(com.github.dockerjava.api.exception.NotFoundException absent){}
                            if(leaks>0 && problem==null)problem=new AssertionError("Owned container leakage");
                        }
                        if(measureResources && metrics.samples==0 && problem==null)problem=new AssertionError("No Docker metrics collected");
                        String row=String.join(",",smoke?"smoke":measureResources?"resources":"timing",warm?"warm-infrastructure":"fresh-infrastructure",size,strategy.name(),String.valueOf(trial),String.valueOf(workers),
                                problem==null?ms(provisioned-start):"NA",problem==null?ms(worked-workStarted):"NA",problem==null?ms(done-cleanupStart):"NA",ms(done-start),ms(cpuDone-cpuStart),
                                measureResources?String.format(Locale.ROOT,"%.3f",metrics.maxCpu):"NA",measureResources?Long.toString(metrics.maxMemory):"NA",
                                Integer.toString(metrics.peakCount),Integer.toString(metrics.samples),problem==null?ms(observer):"NA",problem==null?"PASS":"FAIL",problem==null?"":"measured-or-cleanup",problem==null?"":problem.getClass().getName(),Integer.toString(leaks),Objects.toString(lastForkRun,""));
                        csv.write(row+"\n");csv.flush();System.out.println(row);
                        if(problem!=null)throw new IllegalStateException("Measured attempt failed; raw row retained",problem);
                    }
                }
            }
        }
    }
    private static void exercise(Harness owner,int workers) throws Exception {
        List<Worker> leases=new ArrayList<>();
        try{for(int index=0;index<workers;index++)leases.add(owner.acquire(index));work(owner.strategy,leases);}
        finally{for(int index=leases.size()-1;index>=0;index--)leases.get(index).close();}
    }
    private static Path forkProject, benchmarkOutput;
    private static String lastForkRun;
    private static final Map<String,Long> workerPhases=new LinkedHashMap<>();
    private static final List<String> TESTS = List.of("OneTest","TwoTest","ThreeTest","FourTest","FiveTest","SixTest","SevenTest","EightTest");
    private static void work(Strategy strategy,List<Worker> leases) throws Exception {
        Path run = io.curiousfixes.testbranch.core.internal.PrivateFiles.runDirectory(benchmarkOutput.resolveSibling(benchmarkOutput.getFileName()+".forks"));
        int forks=strategy==Strategy.SEQUENTIAL?1:leases.size();
        lastForkRun=run.getFileName().toString();
        byte[] transportKey=WorkerEnvelope.newKey();
        for (int index=0;index<leases.size();index++) {
            var worker=leases.get(index);var bytes=new ByteArrayOutputStream();
            try(var data=new DataOutputStream(bytes)) {
                data.writeUTF(worker.jdbc);data.writeUTF(worker.user);data.writeUTF(worker.password);
                data.writeUTF(worker.broker);data.writeUTF(worker.topic);data.writeUTF(worker.group);data.writeUTF(worker.tx);
                data.writeUTF(worker.redisHost);data.writeInt(worker.redisPort);data.writeBoolean(worker.resetRedis);
                data.writeInt(forks);data.writeInt(records);data.writeInt(messages);data.writeUTF(migrations.toString());data.writeInt(migrationCount);
            }
            io.curiousfixes.testbranch.core.internal.PrivateFiles.writeAtomic(run.resolve(TESTS.get(index)+".private.encrypted"),WorkerEnvelope.seal(bytes.toByteArray(),TESTS.get(index),transportKey));
        }
        var command=new ArrayList<>(List.of(System.getProperty("benchmark.maven"),"-B","-ntp","--settings",System.getProperty("benchmark.settings"),
                "-Dmaven.repo.local="+System.getProperty("benchmark.repository"),"-Dbenchmark.run="+run,"-DforkCount="+forks,
                "-Dtest="+String.join(",",TESTS.subList(0,leases.size())),"test"));
        var launch=new ProcessBuilder(command).directory(forkProject.toFile()).redirectErrorStream(true).redirectOutput(run.resolve("maven.log").toFile());
        // Inherited environment only: never a Maven argument, system property, report or retained file.
        launch.environment().put("TESTBRANCH_BENCHMARK_EPHEMERAL_KEY",Base64.getEncoder().encodeToString(transportKey));
        Arrays.fill(transportKey,(byte)0);
        var process=launch.start();
        Files.writeString(run.resolve("launcher.properties"),"pid="+process.pid()+"\nstrategy="+strategy+"\nrequestedForks="+forks+"\n");
        if(!process.waitFor(600,TimeUnit.SECONDS))throw new IllegalStateException("Maven benchmark process PENDING; preserve exact launcher and private endpoint witnesses: "+run);
        require(process.exitValue()==0,"Actual Maven-fork workload failed; evidence retained at "+run);
        Set<String> pids=new HashSet<>();
        for(int index=0;index<leases.size();index++) {
            var p=new Properties();try(var reader=Files.newBufferedReader(run.resolve(TESTS.get(index)+".result.properties"))){p.load(reader);}
            require("PASS".equals(p.getProperty("status")),"Missing actual-fork success");
            require(pids.add(p.getProperty("pid")),"Worker process was reused despite requested independent forks");
        }
        Files.writeString(run.resolve("complete.properties"),"status=PASS\nworkerProcesses="+pids.size()+"\nmaximumScheduledForks="+forks+"\n");
    }
    public static void forkedWork(String test) throws Exception {
        System.setProperty("org.springframework.boot.logging.LoggingSystem", "none");
        require(TESTS.contains(test),"Unknown worker class");Path run=Path.of(System.getProperty("benchmark.run"));
        String inherited=System.getenv("TESTBRANCH_BENCHMARK_EPHEMERAL_KEY");require(inherited!=null,"Missing ephemeral worker transport key");
        byte[] key=Base64.getDecoder().decode(inherited);Path packet=run.resolve(test+".private.encrypted");
        require(Files.size(packet)<=65536,"Oversized worker envelope");byte[] plaintext;
        try { plaintext=WorkerEnvelope.open(Files.readString(packet),test,key); } finally { Arrays.fill(key,(byte)0); }
        Worker worker;int scheduledForks;
        try(var data=new DataInputStream(new ByteArrayInputStream(plaintext))) {
            worker=new Worker(data.readUTF(),data.readUTF(),data.readUTF(),data.readUTF(),data.readUTF(),data.readUTF(),data.readUTF(),data.readUTF(),data.readInt(),data.readBoolean(),()->{});
            scheduledForks=data.readInt();records=data.readInt();messages=data.readInt();migrations=Path.of(data.readUTF());migrationCount=data.readInt();
            require(data.available()==0,"Unexpected trailing worker envelope data");
        } finally { Arrays.fill(plaintext,(byte)0); }
        long waiting=System.nanoTime();
        try(var watch=FileSystems.getDefault().newWatchService()) {
            run.register(watch,StandardWatchEventKinds.ENTRY_CREATE);
            Files.writeString(run.resolve(test+".ready"),Long.toString(ProcessHandle.current().pid()));
            long deadline=waiting+TimeUnit.SECONDS.toNanos(120);
            while(true) {
                try(var paths=Files.list(run)){if(paths.filter(path->path.getFileName().toString().endsWith(".ready")).count()>=scheduledForks)break;}
                long remaining=deadline-System.nanoTime();require(remaining>0,"Actual Maven workers did not reach the overlap barrier");
                var readyEvent=watch.poll(remaining,TimeUnit.NANOSECONDS);require(readyEvent!=null,"Actual Maven workers did not overlap");readyEvent.pollEvents();require(readyEvent.reset(),"Worker overlap watch failed");
            }
        }
        long admitted=System.nanoTime(),started=admitted,cpuStarted=cpu();workload(worker);var result=new Properties();
        result.setProperty("forkAdmissionWaitNanos",Long.toString(admitted-waiting));
        result.setProperty("status","PASS");result.setProperty("pid",Long.toString(ProcessHandle.current().pid()));
        result.setProperty("processStart",ProcessHandle.current().info().startInstant().orElseThrow().toString());
        workerPhases.forEach((phaseName,duration)->result.setProperty(phaseName,Long.toString(duration)));
        result.setProperty("elapsedNanos",Long.toString(System.nanoTime()-started));result.setProperty("cpuNanos",Long.toString(cpu()-cpuStarted));
        try(var output=Files.newBufferedWriter(run.resolve(test+".result.properties"))){result.store(output,"No credentials; original workload assertions passed");}
    }
    private static void migrate(String url,String user,String password) {
        var flyway=org.flywaydb.core.Flyway.configure().dataSource(url,user,password).locations("filesystem:"+migrations).cleanDisabled(true).load();
        flyway.migrate();require(flyway.info().applied().length==migrationCount,"Real Flyway history mismatch");
    }
    private static long cpu(){return ((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();}
    private static String ms(long nanos){return String.format(Locale.ROOT,"%.3f",nanos/1_000_000d);}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private record Worker(String jdbc,String user,String password,String broker,String topic,String group,String tx,
                          String redisHost,int redisPort,boolean resetRedis,AutoCloseable cleanup) implements AutoCloseable {
        @Override public void close() throws Exception {cleanup.close();}
    }
    private static final class Harness implements AutoCloseable {
        final Strategy strategy;
        final List<AutoCloseable> infrastructure=new ArrayList<>();
        final List<PostgreSQLContainer<?>> postgres=new ArrayList<>();
        final List<KafkaContainer> brokers=new ArrayList<>();
        final Set<String> ids;
        final Set<String> historicalIds=new LinkedHashSet<>();
        final Set<String> historicalVolumes=new LinkedHashSet<>();
        final String daemonId=org.testcontainers.DockerClientFactory.instance().client().infoCmd().exec().getId();
        PostgreSqlTestBranch pg;
        KafkaTestBranch kafka;
        RedisTestBranch redis;
        GenericContainer<?> sequentialRedis;
        Harness(Strategy strategy,int workers,Set<String> ids) throws Exception {
            this.strategy=strategy;this.ids=ids;
            try {
                if(strategy==Strategy.TESTBRANCH) {
                    String adminPassword=UUID.randomUUID().toString();
                    pg=PostgreSqlTestBranch.builder().adminPassword(adminPassword).maximumPoolSize(2).start();infrastructure.add(pg);owned(pg.containerId());pg.initializeBaseline("SELECT 1;");
                    var inspection=org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(pg.containerId()).exec();
                    String port=inspection.getNetworkSettings().getPorts().getBindings().get(com.github.dockerjava.api.model.ExposedPort.tcp(5432))[0].getHostPortSpec();
                    migrate("jdbc:postgresql://127.0.0.1:"+port+"/"+pg.baselineDatabaseName(),"postgres",adminPassword);
                    kafka=KafkaTestBranch.builder().start();infrastructure.add(kafka);owned(kafka.containerId());
                    redis=RedisTestBranch.builder().start();infrastructure.add(redis);
                } else {
                    int count=strategy==Strategy.DUPLICATED?workers:1;
                    var concurrentStart=new ArrayList<GenericContainer<?>>();
                    for(int n=0;n<count;n++) {
                        var database=new PostgreSQLContainer<>(postgresImage).withPassword(UUID.randomUUID().toString());
                        infrastructure.add(database);loopback(database);concurrentStart.add(database);postgres.add(database);
                        var broker=new KafkaContainer(kafkaImage)
                                .withEnv("CLUSTER_ID",Uuid.randomUuid().toString());
                        infrastructure.add(broker);loopback(broker);concurrentStart.add(broker);brokers.add(broker);
                    }
                    RuntimeException startup=null;
                    try { org.testcontainers.lifecycle.Startables.deepStart(concurrentStart.stream()).join(); }
                    catch(RuntimeException original){startup=new IllegalStateException("Concurrent owned baseline startup failed",original);}
                    for(var provider:concurrentStart)if(provider.getContainerId()!=null)try{owned(provider.getContainerId());}
                    catch(RuntimeException inspection){if(startup==null)startup=new IllegalStateException("Baseline ownership inspection failed",inspection);else startup.addSuppressed(inspection);}
                    if(startup!=null)throw startup;
                    if(strategy==Strategy.SEQUENTIAL) sequentialRedis=redisContainer();
                }
            } catch(Exception failure){try{close();}catch(Exception cleanup){failure.addSuppressed(cleanup);}throw failure;}
        }
        void owned(String id){
            ids.add(id);historicalIds.add(id);
            var state=org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
            for(var mount:state.getMounts())if(mount.getName()!=null)historicalVolumes.add(mount.getName());
            try { Files.writeString(benchmarkOutput.resolveSibling(benchmarkOutput.getFileName()+".ownership.properties"),
                    "daemonId="+daemonId+"\ncontainers="+String.join(",",historicalIds)+"\nvolumes="+String.join(",",historicalVolumes)+"\n"); }
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        GenericContainer<?> redisContainer(){
            var container=new GenericContainer<>(redisImage).withExposedPorts(6379);
            infrastructure.add(container);loopback(container);container.start();owned(container.getContainerId());return container;
        }
        Worker acquire(int index) throws Exception {
            if(strategy==Strategy.TESTBRANCH) {
                var database=pg.acquire("benchmark-"+index);
                var topics=kafka.acquire("benchmark-"+index,"records");
                var cache=redis.acquire("benchmark-"+index);String id=cache.containerId();owned(id);
                return new Worker(database.jdbcUrl(),database.roleName(),database.dataSource().getPassword(),topics.bootstrapServers(),
                        topics.physicalTopic("records"),topics.consumerGroup(),topics.transactionalIdPrefix(),cache.host(),cache.port(),false,
                        ()->{cache.close();ids.remove(id);topics.close();database.close();});
            }
            int server=strategy==Strategy.DUPLICATED?index:0;
            var provider=postgres.get(server);String name="bm_"+UUID.randomUUID().toString().replace("-","");
            String role="bm_role_"+UUID.randomUUID().toString().replace("-","");
            String password=UUID.randomUUID().toString();
            try(var connection=DriverManager.getConnection(provider.getJdbcUrl(),provider.getUsername(),provider.getPassword());var statement=connection.createStatement()) {
                // PostgreSQL DDL does not accept a password bind parameter directly.
                // Its format function quotes the bound identifier/literal before execution.
                try (var format = connection.prepareStatement(
                        "SELECT format('CREATE ROLE %I LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', CAST(? AS text), CAST(? AS text))")) {
                    format.setString(1, role); format.setString(2, password);
                    try (var sql = format.executeQuery()) {
                        if (!sql.next()) throw new SQLException("Missing role DDL");
                        statement.execute(sql.getString(1));
                    }
                }
                statement.execute("CREATE DATABASE "+name+" OWNER "+role);
                statement.execute("REVOKE CONNECT ON DATABASE "+name+" FROM PUBLIC");
            }
            String jdbc=provider.getJdbcUrl().substring(0,provider.getJdbcUrl().lastIndexOf('/')+1)+name;
            migrate(jdbc,role,password);
            String bootstrap=brokers.get(server).getBootstrapServers(),topic="tb-bm-"+UUID.randomUUID();Uuid topicId;
            try(var admin=Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,bootstrap))){topicId=admin.createTopics(List.of(new NewTopic(topic,1,(short)1))).topicId(topic).get(30,TimeUnit.SECONDS);}
            var cache=strategy==Strategy.SEQUENTIAL?sequentialRedis:redisContainer();String id=cache.getContainerId();
            return new Worker(jdbc,role,password,bootstrap,topic,"tb-group-"+UUID.randomUUID(),"tb-tx-"+UUID.randomUUID(),
                    cache.getHost(),cache.getMappedPort(6379),strategy==Strategy.SEQUENTIAL,()->{
                if(strategy!=Strategy.SEQUENTIAL){cache.stop();ids.remove(id);}
                try(var admin=Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,bootstrap))){admin.deleteTopics(TopicCollection.ofTopicIds(List.of(topicId))).all().get(30,TimeUnit.SECONDS);}
                try(var connection=DriverManager.getConnection(provider.getJdbcUrl(),provider.getUsername(),provider.getPassword());var statement=connection.createStatement()){
                    statement.execute("DROP DATABASE "+name+" WITH (FORCE)");statement.execute("DROP ROLE "+role);
                }
            });
        }
        @Override public void close() throws Exception {
            Exception first=null;
            for(int n=infrastructure.size()-1;n>=0;n--)try{infrastructure.get(n).close();}catch(Exception e){if(first==null)first=e;else first.addSuppressed(e);}
            for(String id:historicalIds)try{org.testcontainers.DockerClientFactory.instance().client().inspectContainerCmd(id).exec();
                var failure=new IllegalStateException("Owned container survived cleanup: "+id);
                if(first==null)first=failure;else first.addSuppressed(failure);
            }catch(com.github.dockerjava.api.exception.NotFoundException absent){}
            for(String volume:historicalVolumes)try{
                org.testcontainers.DockerClientFactory.instance().client().inspectVolumeCmd(volume).exec();
                var failure=new IllegalStateException("Owned anonymous volume survived: "+volume);
                if(first==null)first=failure;else first.addSuppressed(failure);
            }catch(com.github.dockerjava.api.exception.NotFoundException absent){}
            require(daemonId.equals(org.testcontainers.DockerClientFactory.instance().client().infoCmd().exec().getId()),"Docker daemon changed; absence cannot qualify cleanup");
            if(first!=null)throw first;ids.clear();
        }
    }
    private static void loopback(GenericContainer<?> container) {
        container.withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                Arrays.stream(command.getExposedPorts()).map(port -> new com.github.dockerjava.api.model.PortBinding(
                        com.github.dockerjava.api.model.Ports.Binding.bindIp("127.0.0.1"), port)).toList()));
    }
    @org.springframework.boot.SpringBootConfiguration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    static class WorkloadApplication { }
    private static void workload(Worker worker) throws Exception {
        String marker=UUID.randomUUID()+":";
        long contextStarted=System.nanoTime();
        try(var context=new org.springframework.boot.builder.SpringApplicationBuilder(WorkloadApplication.class)
                .web(org.springframework.boot.WebApplicationType.NONE).logStartupInfo(false)
                .properties(Map.of("spring.main.banner-mode","off", "spring.datasource.url",worker.jdbc,
                        "spring.datasource.username",worker.user,"spring.datasource.password",worker.password,
                        "spring.datasource.hikari.maximum-pool-size","2","spring.datasource.hikari.minimum-idle","0",
                        "spring.flyway.locations","filesystem:"+migrations,"spring.jmx.enabled","false")).run()) {
            workerPhases.put("springContextInitNanos",System.nanoTime()-contextStarted);
            require(context.getBean(org.springframework.jdbc.core.JdbcTemplate.class).queryForObject("SELECT count(*) FROM benchmark_record",Integer.class)==1,"Spring initialized wrong database");

        long jdbcStarted=System.nanoTime();
        try(var connection=DriverManager.getConnection(worker.jdbc,worker.user,worker.password)){
            workerPhases.put("directDriverConnectionNanos",System.nanoTime()-jdbcStarted);
            connection.setAutoCommit(false);
            try(var query=connection.createStatement();var rows=query.executeQuery("SELECT value FROM benchmark_record WHERE id=0")){require(rows.next()&&"seed".equals(rows.getString(1)),"Seed mismatch");}
            try(var statement=connection.prepareStatement("INSERT INTO benchmark_record VALUES(?,?)")){
                for(int n=1;n<=records;n++){statement.setInt(1,n);statement.setString(2,marker+"value-"+n);statement.addBatch();}statement.executeBatch();
            }connection.commit();
        }
        var redis=RedisClient.create(RedisURI.create(worker.redisHost,worker.redisPort));
        try(var connection=redis.connect()){
            if(worker.resetRedis)connection.sync().flushdb();else require(connection.sync().dbsize()==0,"Redis worker was not empty");
            for(int n=0;n<records;n++)connection.sync().set("same-key-"+n,marker+"value-"+n);
            require((marker+"value-"+(records-1)).equals(connection.sync().get("same-key-"+(records-1))),"Redis mismatch");
        }finally{redis.shutdown();}
        Properties producerProps=new Properties();producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,worker.broker);
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,StringSerializer.class.getName());producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,StringSerializer.class.getName());
        producerProps.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG,worker.tx);
        try(var producer=new KafkaProducer<String,String>(producerProps)){
            producer.initTransactions();producer.beginTransaction();
            for(int n=0;n<messages;n++)producer.send(new ProducerRecord<>(worker.topic,"same-key-"+n,marker+"value-"+n)).get(20,TimeUnit.SECONDS);
            producer.commitTransaction();
        }
        Properties consumerProps=new Properties();consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,worker.broker);consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG,worker.group);
        consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class.getName());consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class.getName());
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");consumerProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG,"read_committed");
        try(var consumer=new KafkaConsumer<String,String>(consumerProps)){
            consumer.subscribe(List.of(worker.topic));int count=0;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(count<messages&&System.nanoTime()<deadline)for(var record:consumer.poll(Duration.ofMillis(250))){require(record.value().startsWith(marker+"value-"),"Kafka mismatch");count++;}
            require(count==messages,"Kafka record count mismatch");consumer.commitSync();
        }
    }
    }
    private static final class Metrics implements AutoCloseable {
        final Set<String> ids; final boolean enabled; final Path output;
        final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor();
        final List<String> observations=new ArrayList<>(List.of("elapsed_ms,owned_containers,cpu_percent,memory_bytes,host_free_bytes"));
        final long started=System.nanoTime();
        volatile double maxCpu; volatile long maxMemory; volatile int peakCount,samples,samplingFailures;
        private boolean closed;
        private volatile Exception samplingFailure;
        Metrics(Set<String> ids,boolean enabled,Path output){this.ids=ids;this.enabled=enabled;this.output=output;
            if(enabled)sampler.scheduleWithFixedDelay(()->{try{sample();}catch(Exception failure){samplingFailure=failure;samplingFailures++;}},1,1,TimeUnit.SECONDS);
        }
        synchronized void sample() throws Exception {
            if(!enabled || ids.isEmpty())return;
            Set<String> expected=Set.copyOf(ids);
            List<String> command=new ArrayList<>(List.of("docker","stats","--no-stream","--no-trunc","--format","{{.ID}},{{.CPUPerc}},{{.MemUsage}}"));command.addAll(expected);
            Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
            try {
                if(!process.waitFor(5,TimeUnit.SECONDS))throw new IllegalStateException("Docker metrics timed out");
                String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                if(process.exitValue()!=0)throw new IllegalStateException("Docker metrics failed: "+output);
                double cpu=0;long memory=0;Set<String> found=new HashSet<>();
                for(String line:output.split("\\R")){
                    String[] fields=line.split(",");
                    if(fields.length!=3||!fields[1].endsWith("%")||!expected.contains(fields[0])||!found.add(fields[0]))
                        throw new IllegalStateException("Incomplete or malformed Docker metrics: "+line);
                    cpu+=Double.parseDouble(fields[1].replace("%",""));memory+=bytes(fields[2].split("/")[0].trim());
                }
                if(!found.equals(expected))throw new IllegalStateException("Docker metrics omitted owned container identities");
                maxCpu=Math.max(maxCpu,cpu);maxMemory=Math.max(maxMemory,memory);peakCount=Math.max(peakCount,found.size());samples++;
                observations.add(ms(System.nanoTime()-started)+","+found.size()+","+String.format(Locale.ROOT,"%.3f",cpu)+","+memory+","+((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize());
            } finally {if(process.isAlive())process.destroyForcibly();}
        }
        static long bytes(String value){String number=value.replaceAll("[^0-9.]","");String unit=value.replaceAll("[0-9. ]","");double scale=switch(unit){case "KiB"->1024;case "MiB"->1024*1024;case "GiB"->1024d*1024*1024;case "kB"->1000;case "MB"->1000000;case "GB"->1000000000;default->1;};return(long)(Double.parseDouble(number)*scale);}
        @Override public void close(){
            if(closed)return;
            sampler.shutdown();
            try{if(!sampler.awaitTermination(8,TimeUnit.SECONDS)){sampler.shutdownNow();throw new IllegalStateException("Metrics sampler did not terminate");}}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();sampler.shutdownNow();throw new IllegalStateException(interrupted);}
            try{if(enabled)Files.write(output,observations);}catch(IOException failure){throw new IllegalStateException("Cannot preserve raw resource observations",failure);}
            closed=true;
            if(samplingFailures>0)throw new IllegalStateException("Resource sampling failures: "+samplingFailures,samplingFailure);
        }
    }
}
