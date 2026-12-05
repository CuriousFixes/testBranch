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
@org.springframework.boot.test.context.SpringBootTest(classes=Application.class, properties={
"spring.flyway.baseline-on-migrate=true","spring.flyway.baseline-version=0","spring.jpa.hibernate.ddl-auto=validate",
"spring.liquibase.enabled=false","spring.kafka.consumer.auto-offset-reset=earliest",
"spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
"spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
"spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
"spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer"})
@io.curiousfixes.testbranch.spring.boot.TestBranchSpringEnvironment(baselineScript="/testbranch-baseline.sql",kafkaTopics={"orders","orders.retry","orders.dlq"},redis=true)
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class Worker {
 @org.springframework.beans.factory.annotation.Autowired EnvironmentSession managed;
 @org.springframework.beans.factory.annotation.Autowired org.springframework.data.redis.core.StringRedisTemplate springRedis;
 @org.springframework.beans.factory.annotation.Autowired org.springframework.kafka.core.KafkaTemplate<String,String> springKafka;
 @org.springframework.beans.factory.annotation.Autowired Application.Inbox inbox;
 @org.springframework.beans.factory.annotation.Autowired AccountRepository accounts;
 @org.springframework.beans.factory.annotation.Autowired AccountService accountService;
 @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate springJdbc;

 @Test void isolatedEnvironmentInActualMavenFork() throws Exception {
  String name = getClass().getSimpleName(), phase = name.endsWith("IT") ? "failsafe" : "surefire";
  Path evidence = Path.of("target", "evidence", phase);
  Files.createDirectories(evidence);
  try (var client = CoordinatorClient.fromDiscovery(Path.of(System.getProperty("testbranch.discoveryFile")))) {
   var process = ProcessHandle.current();
   var lease = managed.lease();
   try {
    var env = lease.environment();
    accounts.saveAndFlush(new Account(100,name));
    assertEquals(name,accounts.findById(100).orElseThrow().value);
    assertEquals(1,springJdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='1' AND success",Integer.class));
    springRedis.opsForValue().set("spring-key",name);
    assertEquals(name,springRedis.opsForValue().get("spring-key"));
    springKafka.executeInTransaction(ops -> ops.send(env.topics().get("orders"),"spring-key",name));
    assertEquals(name,inbox.messages.poll(30,TimeUnit.SECONDS));
    accountService.record(101,name+"-service");
    assertEquals(name+"-service",inbox.messages.poll(30,TimeUnit.SECONDS));
    assertEquals(name+"-service",accountService.value(101));
    accounts.saveAndFlush(new Account(101,"database-changed"));
    assertEquals(name+"-service",accountService.value(101));

    Properties record = new Properties();
    record.setProperty("pid", Long.toString(process.pid()));
    record.setProperty("database", lease.databaseName());
    record.setProperty("server", lease.jdbcUrl().substring(0, lease.jdbcUrl().lastIndexOf('/')));
    record.setProperty("topic", env.topics().get("orders"));
    record.setProperty("group", env.consumerGroup());
    record.setProperty("redis", env.redisHost() + ":" + env.redisPort());
    String redisId = null;
    for (var owned : new com.fasterxml.jackson.databind.ObjectMapper().readTree(client.inspect()).path("leases"))
     if (lease.requestId().equals(owned.path("requestId").asText())) redisId = owned.path("redisContainerId").asText();
    assertNotNull(redisId, "Coordinator omitted active Redis ownership");
    assertTrue(redisId.matches("[a-f0-9]{64}"), "Expected immutable Redis container identity");
    record.setProperty("redisContainerId", redisId);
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
    try (var consumer = new KafkaConsumer<String,String>(consumerProps)) {
     var partition = new TopicPartition(env.topics().get("orders"),0);
     consumer.assign(List.of(partition)); consumer.seekToBeginning(List.of(partition));
     long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); boolean received=false;
     while (!received && System.nanoTime() < until) for (var message : consumer.poll(java.time.Duration.ofMillis(250))) {
      if ("same-key".equals(message.key())) { assertEquals(name,message.value()); received=true; }
     }
     assertTrue(received, "Transactional Kafka message missing");
    }

   } finally { /* Context destruction releases the environment after application shutdown. */ }
  }
 }
}
