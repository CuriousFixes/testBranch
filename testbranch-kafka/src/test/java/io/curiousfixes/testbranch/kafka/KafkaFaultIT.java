package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import java.lang.reflect.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class KafkaFaultIT {
    @Test void realAdministrativeTimeoutDuringPartialCreationRetainsAmbiguityAndPeerOwnership() throws Exception {
        var docker = DockerClientFactory.instance().client();
        var container = new AtomicReference<String>();
        var armed = new AtomicBoolean();
        var paused = new AtomicBoolean();
        var creates = new AtomicInteger();
        var branch = KafkaTestBranch.builder().operationTimeout(Duration.ofSeconds(3))
                .adminFactory(properties -> {
                    Admin delegate = Admin.create(properties);
                    return (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(), new Class<?>[]{Admin.class},
                            (proxy, method, arguments) -> {
                                if (method.getName().equals("createTopics") && armed.get() && creates.incrementAndGet() == 2) {
                                    docker.pauseContainerCmd(container.get()).exec();
                                    paused.set(true);
                                }
                                try { return method.invoke(delegate, arguments); }
                                catch (InvocationTargetException failure) { throw failure.getCause(); }
                            });
                }).start();
        container.set(branch.containerId());
        try {
            var peer = branch.acquire("unaffected", "records");
            org.apache.kafka.common.Uuid original;
            try (Admin admin = admin(peer)) {
                original = admin.describeTopics(List.of(peer.physicalTopic("records")))
                        .allTopicNames().get(10, TimeUnit.SECONDS).get(peer.physicalTopic("records")).topicId();
            }
            armed.set(true);
            long started = System.nanoTime();
            var failure = assertThrows(KafkaTestBranchException.class,
                    () -> branch.acquireByRequestId("partial-timeout", "failed", "one", "two"));
            assertTrue(paused.get(), "Fault must reach the second real topic operation");
            assertTrue(Duration.ofNanos(System.nanoTime() - started).compareTo(Duration.ofSeconds(20)) < 0,
                    "Administrative timeout/compensation exceeded its bounded qualification allowance");
            assertTrue(hasTimeout(failure), "Must observe a real Kafka/future timeout rather than an unrelated failure");
            assertTrue(branch.unresolvedRequestIds().contains("partial-timeout"));
            docker.unpauseContainerCmd(container.get()).exec(); paused.set(false);
            armed.set(false);
            try (Admin admin = admin(peer)) {
                assertEquals(original, admin.describeTopics(List.of(peer.physicalTopic("records")))
                        .allTopicNames().get(15, TimeUnit.SECONDS).get(peer.physicalTopic("records")).topicId());
            }
            send(peer);
            peer.close();
            assertThrows(KafkaTestBranchException.class,
                    () -> branch.acquireByRequestId("partial-timeout", "failed", "one", "two"));
            assertTrue(branch.unresolvedRequestIds().contains("partial-timeout"));
        } finally {
            if (paused.get()) docker.unpauseContainerCmd(container.get()).exec();
            branch.close();
        }
        assertTrue(branch.unresolvedRequestIds().isEmpty());
        assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,
                () -> docker.inspectContainerCmd(container.get()).exec());
    }

    private static boolean hasTimeout(Throwable failure) {
        if (failure instanceof TimeoutException || failure instanceof org.apache.kafka.common.errors.TimeoutException) return true;
        if (failure.getCause() != null && hasTimeout(failure.getCause())) return true;
        for (Throwable suppressed : failure.getSuppressed()) if (hasTimeout(suppressed)) return true;
        return false;
    }

    private static Admin admin(KafkaWorkerLease lease) {
        return Admin.create(Map.of("bootstrap.servers", lease.bootstrapServers(), "default.api.timeout.ms", 15000,
                "request.timeout.ms", 10000));
    }

    private static void send(KafkaWorkerLease lease) throws Exception {
        var properties = new Properties();
        properties.put("bootstrap.servers", lease.bootstrapServers());
        properties.put("key.serializer", StringSerializer.class.getName());
        properties.put("value.serializer", StringSerializer.class.getName());
        try (var producer = new KafkaProducer<String,String>(properties)) {
            producer.send(new ProducerRecord<>(lease.physicalTopic("records"), "same-key", "peer-survived"))
                    .get(15, TimeUnit.SECONDS);
        }
    }
}
