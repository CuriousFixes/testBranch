package io.curiousfixes.testbranch.integration;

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

/** Opt-in measured workload; never runs as a correctness test or asserts a speedup. */
public final class EquivalentWorkloadBenchmark {
    private static final String SCHEMA = "CREATE TABLE benchmark_record(id int PRIMARY KEY,value text NOT NULL);"
            + "INSERT INTO benchmark_record VALUES(0,'seed');"
            + "CREATE TABLE schema_migration(version int PRIMARY KEY);INSERT INTO schema_migration VALUES(1);";
    enum Strategy { SEQUENTIAL, DUPLICATED, MANUAL_SHARED, TESTBRANCH }
    private static DockerImageName postgresImage, kafkaImage;
    private static String redisImage;
    public static void main(String[] args) throws Exception {
        Path output = Path.of(args.length > 0 ? args[0] : ".audit/equivalent-workload.csv");
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        int workers = args.length > 2 ? Integer.parseInt(args[2]) : 2;
        boolean measureResources = args.length > 3 && Boolean.parseBoolean(args[3]);
        if (trials < 3 || workers < 2 || workers > 4) throw new IllegalArgumentException("Use >=3 trials and 2..4 workers.");
        Files.createDirectories(output.toAbsolutePath().getParent());
        // Prepare the packaged images and warm the JVM before either measured mode.
        try (var pg = PostgreSqlTestBranch.builder().start(); var kafka = KafkaTestBranch.builder().start();
             var redis = RedisTestBranch.builder().start(); var cache = redis.acquire("benchmark-image-preparation")) {
            var docker = org.testcontainers.DockerClientFactory.instance().client();
            postgresImage = DockerImageName.parse(docker.inspectContainerCmd(pg.containerId()).exec().getImageId()).asCompatibleSubstituteFor("postgres");
            kafkaImage = DockerImageName.parse(docker.inspectContainerCmd(kafka.containerId()).exec().getImageId()).asCompatibleSubstituteFor("apache/kafka");
            redisImage = docker.inspectContainerCmd(cache.containerId()).exec().getImageId();
            Properties images = new Properties();
            images.setProperty("postgres",postgresImage.asCanonicalNameString());images.setProperty("kafka",kafkaImage.asCanonicalNameString());images.setProperty("redis",redisImage);
            try(var metadata=Files.newOutputStream(output.resolveSibling(output.getFileName()+".images.properties"))){images.store(metadata,"Exact images shared by all benchmark strategies");}
        }
        for (Strategy strategy : Strategy.values()) try (var owner = new Harness(strategy, workers)) {
            for (int index = 0; index < workers; index++) try (var worker = owner.acquire(index)) { workload(worker); }
        }
        try (var csv = Files.newBufferedWriter(output)) {
            csv.write("measurement,mode,strategy,trial,workers,provision_ms,workload_ms,cleanup_ms,total_ms,jvm_cpu_ms,max_observed_container_cpu_percent,max_observed_container_memory_bytes,peak_owned_containers,stats_samples,observer_overhead_ms\n");
            for (boolean warm : new boolean[]{false, true}) {
                Map<Strategy,Harness> warmOwners = new EnumMap<>(Strategy.class);
                try {
                    if (warm) for (Strategy strategy : Strategy.values()) {
                        Harness owner=new Harness(strategy,workers);warmOwners.put(strategy,owner);
                        for(int index=0;index<workers;index++) try(var worker=owner.acquire(index)){workload(worker);}
                    }
                    for (int trial=1;trial<=trials;trial++) {
                        List<Strategy> order = new ArrayList<>(List.of(Strategy.values()));
                        Collections.shuffle(order,new Random(4300L+trial));
                        for (Strategy strategy : order) {
                            long cpuStart=cpu(), start=System.nanoTime();
                            Harness owner=warm?warmOwners.get(strategy):new Harness(strategy,workers);
                            List<Worker> leases=new ArrayList<>();
                            try (Metrics metrics=new Metrics(owner.ids, measureResources)) {
                                try {
                                    for(int n=0;n<workers;n++) leases.add(owner.acquire(n));
                                    metrics.peakCount=Math.max(metrics.peakCount,owner.ids.size());
                                    long provisioned=System.nanoTime(); metrics.sample();
                                    long workStart=System.nanoTime();
                                    if(strategy==Strategy.SEQUENTIAL) for(Worker worker:leases) workload(worker);
                                    else try(var pool=Executors.newFixedThreadPool(workers)) {
                                        List<Future<?>> futures=new ArrayList<>();
                                        for(Worker worker:leases) futures.add(pool.submit(()->{workload(worker);return null;}));
                                        for(var future:futures) future.get(90,TimeUnit.SECONDS);
                                    }
                                    long worked=System.nanoTime(); metrics.sample();
                                    long cleanupStart=System.nanoTime();
                                    for(int n=leases.size()-1;n>=0;n--) leases.get(n).close();
                                    leases.clear();
                                    if(!warm) owner.close();
                                    long done=System.nanoTime();
                                    if(measureResources && metrics.samples==0) throw new IllegalStateException("No Docker resource measurements were collected.");
                                    String row=String.join(",",measureResources?"resources":"timing",warm?"warm-infrastructure":"fresh-infrastructure",strategy.name(),String.valueOf(trial),String.valueOf(workers),
                                            ms(provisioned-start),ms(worked-workStart),ms(done-cleanupStart),ms(done-start),ms(cpu()-cpuStart),
                                            measureResources?String.format(Locale.ROOT,"%.3f",metrics.maxCpu):"NA",measureResources?Long.toString(metrics.maxMemory):"NA",
                                            Integer.toString(metrics.peakCount),Integer.toString(metrics.samples),ms((workStart-provisioned)+(cleanupStart-worked)));
                                    csv.write(row+"\n");csv.flush();System.out.println(row);
                                } finally {
                                    for(Worker worker:leases) try{worker.close();}catch(Exception ignored){ }
                                    if(!warm) owner.close();
                                }
                            }
                        }
                    }
                } finally { for(Harness owner:warmOwners.values()) owner.close(); }
            }
        }
    }
    private static long cpu(){return ((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();}
    private static String ms(long nanos){return String.format(Locale.ROOT,"%.3f",nanos/1_000_000d);}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private record Worker(String jdbc,String user,String password,String broker,String topic,String group,String tx,
                          String redisHost,int redisPort,AutoCloseable cleanup) implements AutoCloseable {
        @Override public void close() throws Exception {cleanup.close();}
    }
    private static final class Harness implements AutoCloseable {
        final Strategy strategy;
        final List<AutoCloseable> infrastructure=new ArrayList<>();
        final List<PostgreSQLContainer<?>> postgres=new ArrayList<>();
        final List<KafkaContainer> brokers=new ArrayList<>();
        final Set<String> ids=ConcurrentHashMap.newKeySet();
        PostgreSqlTestBranch pg;
        KafkaTestBranch kafka;
        RedisTestBranch redis;
        GenericContainer<?> sequentialRedis;
        Harness(Strategy strategy,int workers) throws Exception {
            this.strategy=strategy;
            try {
                if(strategy==Strategy.TESTBRANCH) {
                    pg=PostgreSqlTestBranch.builder().start();infrastructure.add(pg);ids.add(pg.containerId());pg.initializeBaseline(SCHEMA);
                    kafka=KafkaTestBranch.builder().start();infrastructure.add(kafka);ids.add(kafka.containerId());
                    redis=RedisTestBranch.builder().start();infrastructure.add(redis);
                } else {
                    int count=strategy==Strategy.DUPLICATED?workers:1;
                    for(int n=0;n<count;n++) {
                        var database=new PostgreSQLContainer<>(postgresImage).withPassword(UUID.randomUUID().toString());
                        infrastructure.add(database);loopback(database);database.start();postgres.add(database);ids.add(database.getContainerId());
                        var broker=new KafkaContainer(kafkaImage)
                                .withEnv("CLUSTER_ID",Uuid.randomUuid().toString());
                        infrastructure.add(broker);loopback(broker);broker.start();brokers.add(broker);ids.add(broker.getContainerId());
                    }
                    if(strategy==Strategy.SEQUENTIAL) sequentialRedis=redisContainer();
                }
            } catch(Exception failure){try{close();}catch(Exception cleanup){failure.addSuppressed(cleanup);}throw failure;}
        }
        GenericContainer<?> redisContainer(){
            var container=new GenericContainer<>(redisImage).withExposedPorts(6379);
            infrastructure.add(container);loopback(container);container.start();ids.add(container.getContainerId());return container;
        }
        Worker acquire(int index) throws Exception {
            if(strategy==Strategy.TESTBRANCH) {
                var database=pg.acquire("benchmark-"+index);
                var topics=kafka.acquire("benchmark-"+index,"records");
                var cache=redis.acquire("benchmark-"+index);String id=cache.containerId();ids.add(id);
                return new Worker(database.jdbcUrl(),database.roleName(),database.dataSource().getPassword(),topics.bootstrapServers(),
                        topics.physicalTopic("records"),topics.consumerGroup(),topics.transactionalIdPrefix(),cache.host(),cache.port(),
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
            try(var connection=DriverManager.getConnection(jdbc,role,password);var statement=connection.createStatement()){statement.execute(SCHEMA);}
            String bootstrap=brokers.get(server).getBootstrapServers(),topic="tb-bm-"+UUID.randomUUID();Uuid topicId;
            try(var admin=Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,bootstrap))){topicId=admin.createTopics(List.of(new NewTopic(topic,1,(short)1))).topicId(topic).get(30,TimeUnit.SECONDS);}
            var cache=strategy==Strategy.SEQUENTIAL?sequentialRedis:redisContainer();String id=cache.getContainerId();
            return new Worker(jdbc,role,password,bootstrap,topic,"tb-group-"+UUID.randomUUID(),"tb-tx-"+UUID.randomUUID(),
                    cache.getHost(),cache.getMappedPort(6379),()->{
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
            if(first!=null)throw first;ids.clear();
        }
    }
    private static void loopback(GenericContainer<?> container) {
        container.withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                Arrays.stream(command.getExposedPorts()).map(port -> new com.github.dockerjava.api.model.PortBinding(
                        com.github.dockerjava.api.model.Ports.Binding.bindIp("127.0.0.1"), port)).toList()));
    }
    private static void workload(Worker worker) throws Exception {
        try(var connection=DriverManager.getConnection(worker.jdbc,worker.user,worker.password)){
            connection.setAutoCommit(false);
            try(var query=connection.createStatement();var rows=query.executeQuery("SELECT value FROM benchmark_record WHERE id=0")){require(rows.next()&&"seed".equals(rows.getString(1)),"Seed mismatch");}
            try(var statement=connection.prepareStatement("INSERT INTO benchmark_record VALUES(?,?)")){
                for(int n=1;n<=100;n++){statement.setInt(1,n);statement.setString(2,"value-"+n);statement.addBatch();}statement.executeBatch();
            }connection.commit();
        }
        var redis=RedisClient.create(RedisURI.create(worker.redisHost,worker.redisPort));
        try(var connection=redis.connect()){
            connection.sync().flushdb();
            for(int n=0;n<100;n++)connection.sync().set("same-key-"+n,"value-"+n);
            require("value-99".equals(connection.sync().get("same-key-99")),"Redis mismatch");
        }finally{redis.shutdown();}
        Properties producerProps=new Properties();producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,worker.broker);
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,StringSerializer.class.getName());producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,StringSerializer.class.getName());
        producerProps.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG,worker.tx);
        try(var producer=new KafkaProducer<String,String>(producerProps)){
            producer.initTransactions();producer.beginTransaction();
            for(int n=0;n<10;n++)producer.send(new ProducerRecord<>(worker.topic,"same-key-"+n,"value-"+n)).get(20,TimeUnit.SECONDS);
            producer.commitTransaction();
        }
        Properties consumerProps=new Properties();consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,worker.broker);consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG,worker.group);
        consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class.getName());consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class.getName());
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");consumerProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG,"read_committed");
        try(var consumer=new KafkaConsumer<String,String>(consumerProps)){
            consumer.subscribe(List.of(worker.topic));int count=0;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(count<10&&System.nanoTime()<deadline)for(var record:consumer.poll(Duration.ofMillis(250))){require(record.value().startsWith("value-"),"Kafka mismatch");count++;}
            require(count==10,"Kafka record count mismatch");consumer.commitSync();
        }
    }
    private static final class Metrics implements AutoCloseable {
        final Set<String> ids;
        final boolean enabled;
        final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor();
        volatile double maxCpu;
        volatile long maxMemory;
        volatile int peakCount,samples;
        Metrics(Set<String> ids,boolean enabled){this.ids=ids;this.enabled=enabled;if(enabled)sampler.scheduleWithFixedDelay(()->{try{sample();}catch(Exception ignored){}},1,1,TimeUnit.SECONDS);}
        synchronized void sample() throws Exception {
            if(!enabled || ids.isEmpty())return;
            List<String> command=new ArrayList<>(List.of("docker","stats","--no-stream","--format","{{.CPUPerc}},{{.MemUsage}}"));command.addAll(ids);
            Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
            if(!process.waitFor(5,TimeUnit.SECONDS)){process.destroyForcibly();return;}
            double cpu=0;long memory=0;int count=0;
            for(String line:new String(process.getInputStream().readAllBytes()).split("\\R")){
                String[] fields=line.split(",");if(fields.length!=2||!fields[0].endsWith("%"))continue;
                cpu+=Double.parseDouble(fields[0].replace("%",""));memory+=bytes(fields[1].split("/")[0].trim());count++;
            }
            if(count>0){maxCpu=Math.max(maxCpu,cpu);maxMemory=Math.max(maxMemory,memory);peakCount=Math.max(peakCount,count);samples++;}
        }
        static long bytes(String value){String number=value.replaceAll("[^0-9.]","");String unit=value.replaceAll("[0-9. ]","");double scale=switch(unit){case "KiB"->1024;case "MiB"->1024*1024;case "GiB"->1024d*1024*1024;case "kB"->1000;case "MB"->1000000;case "GB"->1000000000;default->1;};return(long)(Double.parseDouble(number)*scale);}
        @Override public void close(){sampler.shutdownNow();}
    }
}
