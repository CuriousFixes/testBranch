package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KafkaTestBranchIT {
    @Test
    void identicalLogicalTopicsAndGroupsRemainIndependent() throws Exception {
        try (KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start()) {
            try (KafkaWorkerLease one = branch.acquire("kafka-one", "orders", "orders.retry", "orders.dlq");
                 KafkaWorkerLease two = branch.acquire("kafka-two", "orders", "orders.retry", "orders.dlq")) {
                assertNotEquals(one.physicalTopic("orders"), two.physicalTopic("orders"));
                assertNotEquals(one.consumerGroup(), two.consumerGroup());

                KafkaProducer<String, String> producerOne = producer(one.bootstrapServers(), false);
                KafkaProducer<String, String> producerTwo = producer(two.bootstrapServers(), false);
                try {
                    producerOne.send(new ProducerRecord<>(one.physicalTopic("orders"), "same-key", "one")).get(10, TimeUnit.SECONDS);
                    producerTwo.send(new ProducerRecord<>(two.physicalTopic("orders"), "same-key", "two")).get(10, TimeUnit.SECONDS);
                } finally {
                    producerOne.close(Duration.ofSeconds(10));
                    producerTwo.close(Duration.ofSeconds(10));
                }

                assertEquals("one", consumeOne(one, "orders", "same-key"));
                assertEquals("two", consumeOne(two, "orders", "same-key"));
            }
        }
    }

    @Test
    void concurrentWorkerProvisioningAndRepeatedCleanupAreSafe() throws Exception {
        try (KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start()) {
            ExecutorService executor = Executors.newFixedThreadPool(6);
            CountDownLatch ready = new CountDownLatch(6);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<KafkaWorkerLease>> futures = new ArrayList<>();
                for (int index = 0; index < 6; index++) {
                    int workerIndex = index;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        return branch.acquire("concurrent-" + workerIndex, "events", "events.retry");
                    }));
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                List<KafkaWorkerLease> leases = new ArrayList<>();
                for (Future<KafkaWorkerLease> future : futures) {
                    leases.add(future.get(30, TimeUnit.SECONDS));
                }
                assertEquals(6, leases.stream().map(KafkaWorkerLease::consumerGroup).distinct().count());

                for (KafkaWorkerLease lease : leases) {
                    assertTrue(topicExists(lease, lease.physicalTopic("events")));
                }

                leases.forEach(KafkaWorkerLease::close);
                leases.forEach(KafkaWorkerLease::close);
                for (KafkaWorkerLease lease : leases) {
                    assertTrue(lease.isClosed());
                }
            } finally {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void duplicateWorkerNamesAndDuplicateRequestIdsRemainIsolated() throws Exception {
        try (KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start()) {
            String request = "req-" + UUID.randomUUID();
            try (KafkaWorkerLease first = branch.acquireByRequestId(request, "duplicate", "orders")) {
                assertEquals(first, branch.acquireByRequestId(request, "duplicate", "orders"));
                assertThrows(KafkaTestBranchException.class,
                        () -> branch.acquireByRequestId(request, "other-worker", "orders"));

                try (KafkaWorkerLease second = branch.acquire("duplicate", "orders")) {
                    assertNotEquals(first.physicalTopic("orders"), second.physicalTopic("orders"));
                    assertNotEquals(first.consumerGroup(), second.consumerGroup());

                    KafkaProducer<String, String> producer = producer(second.bootstrapServers(), false);
                    try {
                        producer.send(new ProducerRecord<>(second.physicalTopic("orders"), "duplicate-key", "second")).get(10, TimeUnit.SECONDS);
                    } finally {
                        producer.close(Duration.ofSeconds(10));
                    }
                    assertEquals("second", consumeOne(second, "orders", "duplicate-key"));
                }

                assertTrue(topicExists(first, first.physicalTopic("orders")));
            }
        }
    }

    @Test
    void retryAndDlqPhysicalTopicsRemainWorkerSpecific() throws Exception {
        try (KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start()) {
            try (KafkaWorkerLease lease = branch.acquire("retry-worker", "orders.retry", "orders.dlq")) {
                assertFalse(lease.physicalTopic("orders.retry").equals("orders.retry"));
                assertFalse(lease.physicalTopic("orders.dlq").equals("orders.dlq"));
                assertTrue(topicExists(lease, lease.physicalTopic("orders.retry")));
                assertTrue(topicExists(lease, lease.physicalTopic("orders.dlq")));
            }
        }
    }

    @Test
    void transactionalProducerRecordsCommitIntoOwnedTopic() throws Exception {
        try (KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start()) {
            try (KafkaWorkerLease lease = branch.acquire("transaction-worker", "transactions")) {
                KafkaProducer<String, String> producer = producer(lease.bootstrapServers(), true);
                try {
                    producer.initTransactions();
                    producer.beginTransaction();
                    producer.send(new ProducerRecord<>(lease.physicalTopic("transactions"), "tx-key", "committed")).get(10, TimeUnit.SECONDS);
                    producer.commitTransaction();
                } finally {
                    producer.close(Duration.ofSeconds(10));
                }

                assertEquals("committed", consumeOne(lease, "transactions", "tx-key"));
            }
        }
    }

    @Test
    void shutdownRejectsNewWorkersAndRepeatedCloseIsSafe() throws Exception {
        KafkaTestBranch branch = KafkaTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(30))
                .start();
        branch.close();
        branch.close();
        assertThrows(KafkaTestBranchException.class,
                () -> branch.acquire("after-close", "orders"));
    }

    private static KafkaProducer<String, String> producer(String bootstrapServers, boolean transactional) {
        Properties properties = new Properties();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        properties.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        properties.put(ProducerConfig.ACKS_CONFIG, "all");
        if (transactional) {
            properties.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG,
                    "tb-tx-" + java.util.UUID.randomUUID());
        }
        return new KafkaProducer<>(properties);
    }

    private static String consumeOne(KafkaWorkerLease lease, String logicalTopic, String key) {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, lease.bootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, lease.consumerGroup() + "-" + key);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(properties)) {
            String physicalTopic = lease.physicalTopic(logicalTopic);
            consumer.assign(List.of(new TopicPartition(physicalTopic, 0)));
            consumer.seekToBeginning(List.of(new TopicPartition(physicalTopic, 0)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(250))) {
                    if (key.equals(record.key())) {
                        consumer.commitSync();
                        return record.value();
                    }
                }
            }
            throw new AssertionError("No Kafka record received for key " + key
                    + " from topic " + physicalTopic);
        }
    }

    private static boolean topicExists(KafkaWorkerLease lease, String topic) throws Exception {
        Properties properties = new Properties();
        properties.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, lease.bootstrapServers());
        try (Admin admin = Admin.create(properties)) {
            return admin.describeTopics(List.of(topic)).allTopicNames().get(
                    10, TimeUnit.SECONDS).containsKey(topic);
        }
    }
}
