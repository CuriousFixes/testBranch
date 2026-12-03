package fixture;
import io.curiousfixes.testbranch.coordinator.*;
import org.junit.jupiter.api.Test;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.*;
import org.apache.kafka.common.serialization.*;
import io.lettuce.core.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
public abstract class Worker {
 @Test void isolatedEnvironmentInActualMavenFork() throws Exception {
  String name = getClass().getSimpleName(), phase = name.endsWith("IT") ? "failsafe" : "surefire";
  Path evidence = Path.of("target", "evidence", phase);
  Files.createDirectories(evidence);
  try (var client = CoordinatorClient.fromDiscovery(Path.of(System.getProperty("testbranch.discoveryFile")))) {
   var process = ProcessHandle.current();
   var lease = client.acquire(name, name, process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
   try {
    var env = lease.environment();
    Properties record = new Properties();
    record.setProperty("pid", Long.toString(process.pid()));
    record.setProperty("processStartMillis",Long.toString(process.info().startInstant().orElseThrow().toEpochMilli()));
    record.setProperty("database", lease.databaseName());
    record.setProperty("server", lease.jdbcUrl().substring(0, lease.jdbcUrl().lastIndexOf('/')));
    record.setProperty("topic", env.topics().get("orders"));
    record.setProperty("group", env.consumerGroup());
    record.setProperty("redis", env.redisHost() + ":" + env.redisPort());
    RedisClient identityClient = RedisClient.create(RedisURI.create(env.redisHost(),env.redisPort()));
    try (var connection = identityClient.connect()) { for(String line : connection.sync().info("server").split("\\r?\\n")) if(line.startsWith("run_id:")) record.setProperty("redisRunId",line.substring(7)); } finally { identityClient.shutdown(); }
    try (var admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, env.kafkaBootstrapServers()))) {
     record.setProperty("broker", admin.describeCluster().clusterId().get(20, TimeUnit.SECONDS));
    }
    try (var output = Files.newOutputStream(evidence.resolve(name + ".properties"))) { record.store(output, "No credentials"); }
    int count = Integer.parseInt(System.getProperty("fixture.forks"));
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    while (true) {
     try (var files = Files.list(evidence)) { if (files.count() >= count) break; }
     if (System.nanoTime() > deadline) throw new AssertionError("Actual Maven forks did not overlap");
     Thread.sleep(25);
    }
    try (var conn = DriverManager.getConnection(lease.jdbcUrl(), lease.username(), lease.password());
         var statement = conn.prepareStatement("INSERT INTO account VALUES (1, ?)")) {
     conn.setAutoCommit(false); statement.setString(1, name); statement.executeUpdate(); conn.commit();
     try (var rows = conn.createStatement().executeQuery("SELECT value FROM account WHERE id=1")) { assertTrue(rows.next()); assertEquals(name, rows.getString(1)); }
    }
    RedisClient redis = RedisClient.create(RedisURI.create(env.redisHost(), env.redisPort()));
    try (var connection = redis.connect()) { connection.sync().set("same-key", name); assertEquals(name, connection.sync().get("same-key")); }
    finally { redis.shutdown(); }
    Properties props = new Properties();
    props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, env.kafkaBootstrapServers());
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    props.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, env.transactionalIdPrefix() + "-producer");
    try (var producer = new KafkaProducer<String,String>(props)) {
     producer.initTransactions(); producer.beginTransaction();
     producer.send(new ProducerRecord<>(env.topics().get("orders"), "same-key", name)).get(20, TimeUnit.SECONDS);
     producer.commitTransaction();
    }
    Properties consumerProps = new Properties();
    consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, env.kafkaBootstrapServers());
    consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG, env.consumerGroup());
    consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    consumerProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
    consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    try (var consumer = new KafkaConsumer<String,String>(consumerProps)) {
     var partition = new TopicPartition(env.topics().get("orders"),0);
     consumer.subscribe(List.of(env.topics().get("orders")));
     long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); boolean received=false;
     while (!received && System.nanoTime() < until) for (var message : consumer.poll(java.time.Duration.ofMillis(250))) {
      assertEquals(name,message.value()); received=true;
     }
     assertTrue(received, "Transactional Kafka message missing"); consumer.commitSync(); assertEquals(env.consumerGroup(), consumer.groupMetadata().groupId());
    }
    if (Boolean.getBoolean("fixture.killOwner") && name.equals("OneTest")) {
     Properties owner=new Properties(); owner.setProperty("discovery",System.getProperty("testbranch.discoveryFile")); owner.setProperty("ownerPid",System.getProperty("testbranch.ownerPid"));
     try(var output=Files.newOutputStream(Path.of("target","killed-owner.properties"))) {owner.store(output,"Owned Maven process to terminate");}
     ProcessHandle.of(Long.parseLong(owner.getProperty("ownerPid"))).orElseThrow().destroyForcibly(); Runtime.getRuntime().halt(19);
    }
    if (Boolean.getBoolean("fixture.kill") && name.equals("OneTest")) Runtime.getRuntime().halt(17);
    if (Boolean.getBoolean("fixture.fail") && name.equals(System.getProperty("fixture.failClass","OneTest"))) fail("intentional qualification failure");
   } finally { client.release(lease); client.release(lease); }
  }
 }
}
