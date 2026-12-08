package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.TopicCollection;
import org.apache.kafka.common.Uuid;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class KafkaOwnershipIT {
    @Test void adminCloseFailureCannotReplaceTheOriginalCleanupFailure() throws Exception {
        var armed = new AtomicBoolean();
        var original = new IllegalStateException("original topic deletion failure");
        var shutdown = new IllegalStateException("subsequent admin shutdown failure");
        try (var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            if (method.getName().equals("deleteTopics") && armed.get()) throw original;
            Object result = invoke(method, delegate, args);
            if (method.getName().equals("close") && armed.getAndSet(false)) throw shutdown;
            return result;
        })).start()) {
            var lease = branch.acquire("original-cause", "a.b"); armed.set(true);
            var failure = assertThrows(KafkaTestBranchException.class, lease::close);
            assertSame(original, failure.getCause());
            assertEquals(0, original.getSuppressed().length, "Do not mutate a backend-owned primary failure");
            assertTrue(List.of(failure.getSuppressed()).contains(shutdown), "Preserve secondary shutdown failure on the fresh aggregate");
            assertTrue(lease.isCleanupPending());
            assertTrue(branch.unresolvedRequestIds().contains(lease.requestId()));
            lease.close(); assertTrue(lease.isClosed());
        }
    }
    @Test void deletionConfirmationAvoidsTheZeroIdMetadataDecoderAndPreservesAReplacement() throws Exception {
        var topics = new org.apache.kafka.common.message.MetadataResponseData.MetadataResponseTopicCollection();
        topics.add(new org.apache.kafka.common.message.MetadataResponseData.MetadataResponseTopic()
                .setName("deleted-topic").setTopicId(Uuid.ZERO_UUID)
                .setErrorCode(org.apache.kafka.common.protocol.Errors.UNKNOWN_TOPIC_ID.code()));
        var response = new org.apache.kafka.common.requests.MetadataResponse(
                new org.apache.kafka.common.message.MetadataResponseData().setTopics(topics), (short) 12);
        var originalDecoderFailure = assertThrows(IllegalStateException.class, response::errorsByTopicId);
        assertEquals("Use errors() when managing topic using topic name", originalDecoderFailure.getMessage());
        var physical = new AtomicReference<String>(); var replacement = new AtomicReference<Uuid>();
        var byIdDescriptions = new AtomicInteger();
        try (var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            if (physical.get() != null && method.getName().equals("describeTopics") && args[0] instanceof TopicCollection.TopicIdCollection ids) {
                byIdDescriptions.incrementAndGet();
                var failed = new org.apache.kafka.common.internals.KafkaFutureImpl<TopicDescription>();
                failed.completeExceptionally(originalDecoderFailure);
                var factory = DescribeTopicsResult.class.getDeclaredMethod("ofTopicIds", Map.class); factory.setAccessible(true);
                return factory.invoke(null, Map.of(ids.topicIds().iterator().next(), failed));
            }
            Object result = invoke(method, delegate, args);
            if (method.getName().equals("deleteTopics") && physical.get() != null && replacement.get() == null) {
                ((DeleteTopicsResult) result).all().get(20, TimeUnit.SECONDS);
                replacement.set(delegate.createTopics(List.of(new NewTopic(physical.get(), 1, (short) 1)))
                        .topicId(physical.get()).get(20, TimeUnit.SECONDS));
            }
            return result;
        })).start(); var peer = branch.acquire("independent-peer", "a.b")) {
            var victim = branch.acquire("confirmation", "a.b"); physical.set(victim.physicalTopic("a.b"));
            Uuid original = topicId(victim, physical.get());
            victim.close();
            assertTrue(victim.isClosed()); assertNotEquals(original, replacement.get());
            assertEquals(replacement.get(), topicId(victim, physical.get(), replacement.get()));
            assertEquals(0, byIdDescriptions.get(), "Do not enter the ID-only decoder to establish deletion");
            send(peer);
        }
    }

    @Test void zeroIdListingRetainsOwnershipUntilExplicitCleanupRetry() throws Exception {
        var invalid = new AtomicBoolean(true);
        try (var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            if (method.getName().equals("listTopics") && invalid.getAndSet(false)) {
                var future = new org.apache.kafka.common.internals.KafkaFutureImpl<Map<String, TopicListing>>();
                future.complete(Map.of("unidentified", new TopicListing("unidentified", Uuid.ZERO_UUID, false)));
                var constructor = ListTopicsResult.class.getDeclaredConstructor(org.apache.kafka.common.KafkaFuture.class);
                constructor.setAccessible(true); return constructor.newInstance(future);
            }
            return invoke(method, delegate, args);
        })).start(); var peer = branch.acquire("snapshot-peer", "a.b")) {
            var lease = branch.acquire("unverified-snapshot", "a.b");
            var failure = assertThrows(KafkaTestBranchException.class, lease::close);
            assertTrue(failure.getCause().getMessage().contains("snapshot contains an unidentified topic"));
            assertTrue(lease.isCleanupPending()); assertFalse(lease.isClosed());
            assertTrue(branch.unresolvedRequestIds().contains(lease.requestId()));
            lease.close(); lease.close(); assertTrue(lease.isClosed());
            send(peer);
        }
    }
    @org.junit.jupiter.api.Test void failedStartupRetainsTheAcknowledgedIdAndLeavesThePeerUsable() {
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        try (var peer = KafkaTestBranch.builder().start(); var initial = peer.acquire("startup-peer", "records")) {
            String bootstrap = initial.bootstrapServers(); int port = Integer.parseInt(bootstrap.substring(bootstrap.lastIndexOf(':') + 1));
            var failure = assertThrows(KafkaTestBranchException.class, () -> KafkaTestBranch.builder().configureForTest(container ->
                    container.withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                            new com.github.dockerjava.api.model.PortBinding(com.github.dockerjava.api.model.Ports.Binding
                                    .bindIpAndPort("127.0.0.1", port), command.getExposedPorts()[0])))).start());
            var match = java.util.regex.Pattern.compile("acknowledgedContainerId=([a-f0-9]{64})").matcher(failure.getMessage());
            assertTrue(match.find(), "Failed startup lost the immutable creation acknowledgement");
            String failed = match.group(1); assertNotEquals(peer.containerId(), failed);
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class, () -> docker.inspectContainerCmd(failed).exec());
            try (var healthy = peer.acquire("still-owned", "records")) { assertFalse(healthy.isClosed()); }
        }
    }
    @Test void workerAndLogicalSanitizationAndTruncationCollisionsAreIndependent() throws Exception {
        try (var branch = KafkaTestBranch.builder().start()) {
            String longName = "a".repeat(300);
            List<KafkaWorkerLease> leases = new ArrayList<>();
            for (String worker : List.of("Same", "Same", "a.b", "a-b", longName + "1", longName + "2"))
                leases.add(branch.acquire(worker, "a.b", "a-b", longName + "1", longName + "2"));
            assertEquals(24, leases.stream().flatMap(l -> l.topicMappings().values().stream()).distinct().count());
            assertEquals(6, leases.stream().map(KafkaWorkerLease::transactionalIdPrefix).distinct().count());
            for (var lease : leases) { send(lease); lease.close(); assertTrue(lease.isClosed()); }
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        }
    }

    @Test void concurrentDuplicateRequestsHaveOneAllocationAndReleasedIdsAreStale() throws Exception {
        try (var branch = KafkaTestBranch.builder().start(); var executor = Executors.newFixedThreadPool(8)) {
            List<Future<KafkaWorkerLease>> futures = new ArrayList<>();
            CountDownLatch start = new CountDownLatch(1);
            for (int n = 0; n < 8; n++) futures.add(executor.submit(() -> {
                start.await(); return branch.acquireByRequestId("same-request", "worker", "a.b");
            }));
            start.countDown();
            var lease = futures.getFirst().get(60, TimeUnit.SECONDS);
            for (var future : futures) assertSame(lease, future.get(60, TimeUnit.SECONDS));
            assertThrows(KafkaTestBranchException.class, () -> branch.acquireByRequestId("same-request", "other", "a.b"));
            send(lease);
            lease.close();
            assertThrows(KafkaTestBranchException.class, () -> branch.acquireByRequestId("same-request", "worker", "a.b"));
        }
    }

    @Test void partialCreationAndTopicExistsNeverDeleteOtherWorkers() throws Exception {
        String foreign = "tb-existing-" + UUID.randomUUID();
        String partial = "tb-partial-" + UUID.randomUUID();
        Queue<String> names = new ArrayDeque<>(List.of(foreign, partial, foreign));
        try (var branch = KafkaTestBranch.builder().topicNames(names::remove).start();
             var first = branch.acquire("first", "a.b")) {
            Uuid firstId = topicId(first, foreign);
            assertThrows(KafkaTestBranchException.class, () -> branch.acquire("competitor", "one", "two"));
            assertEquals(firstId, topicId(first, foreign));
            try (Admin admin = admin(first)) {
                assertFalse(admin.listTopics().names().get(20, TimeUnit.SECONDS).contains(partial));
            }
            send(first);
            assertEquals(Set.of(first.requestId()), branch.unresolvedRequestIds());
        }
    }

    @Test void cleanupFailureRetainsOwnershipAndCanBeRetried() throws Exception {
        AtomicBoolean failDelete = new AtomicBoolean(true);
        try (var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            if (method.getName().equals("deleteTopics") && failDelete.getAndSet(false))
                throw new IllegalStateException("injected delete failure");
            return invoke(method, delegate, args);
        })).start()) {
            var lease = branch.acquire("retry", "a.b");
            assertThrows(KafkaTestBranchException.class, lease::close);
            assertFalse(lease.isClosed());
            assertTrue(lease.isCleanupPending());
            assertEquals(Set.of(lease.requestId()), branch.unresolvedRequestIds());
            lease.close();
            assertTrue(lease.isClosed());
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        }
    }

    @Test void lostDeleteResponseCannotDeleteSameNameReplacement() throws Exception {
        AtomicBoolean loseResponse = new AtomicBoolean(true);
        try (var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            Object result = invoke(method, delegate, args);
            if (method.getName().equals("deleteTopics") && loseResponse.getAndSet(false)) {
                ((DeleteTopicsResult) result).all().get(20, TimeUnit.SECONDS);
                throw new IllegalStateException("delete response lost");
            }
            return result;
        })).start()) {
            var lease = branch.acquire("replacement", "a.b");
            String physical = lease.physicalTopic("a.b");
            Uuid original = topicId(lease, physical);
            assertThrows(KafkaTestBranchException.class, lease::close);
            try (Admin admin = admin(lease)) {
                Uuid replacement = admin.createTopics(List.of(new NewTopic(physical, 1, (short) 1)))
                        .topicId(physical).get(20, TimeUnit.SECONDS);
                assertNotEquals(original, replacement);
                lease.close();
                assertTrue(lease.isClosed());
                assertEquals(replacement, topicId(lease, physical, replacement));
            }
        }
    }

    @Test void lostCreateResponseRemainsAmbiguousUntilPrivateBrokerDestruction() throws Exception {
        AtomicBoolean loseResponse = new AtomicBoolean(false);
        KafkaTestBranch branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            Object result = invoke(method, delegate, args);
            if (method.getName().equals("createTopics") && loseResponse.get()) {
                ((CreateTopicsResult) result).all().get(20, TimeUnit.SECONDS);
                throw new IllegalStateException("create response lost");
            }
            return result;
        })).start();
        try {
            var active = branch.acquire("active", "a.b");
            loseResponse.set(true);
            assertThrows(KafkaTestBranchException.class, () -> branch.acquireByRequestId("ambiguous", "failed", "a.b"));
            assertTrue(branch.unresolvedRequestIds().contains("ambiguous"));
            send(active);
            active.close();
        } finally { branch.close(); }
        assertTrue(branch.unresolvedRequestIds().isEmpty());
    }

    @Test void acquisitionRacingShutdownCannotEscapeCleanup() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
        var branch = KafkaTestBranch.builder().adminFactory(props -> intercept(Admin.create(props), (method, args, delegate) -> {
            if (method.getName().equals("createTopics")) { entered.countDown(); assertTrue(resume.await(20, TimeUnit.SECONDS)); }
            return invoke(method, delegate, args);
        })).start();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var acquisition = executor.submit(() -> branch.acquire("racing", "a.b"));
            assertTrue(entered.await(20, TimeUnit.SECONDS));
            var shutdown = executor.submit(branch::close);
            resume.countDown();
            KafkaWorkerLease lease = null;
            try { lease = acquisition.get(40, TimeUnit.SECONDS); }
            catch (ExecutionException failure) { assertInstanceOf(KafkaTestBranchException.class, failure.getCause()); }
            shutdown.get(40, TimeUnit.SECONDS);
            if (lease != null) assertTrue(lease.isClosed());
            assertTrue(branch.unresolvedRequestIds().isEmpty());
            assertThrows(KafkaTestBranchException.class, () -> branch.acquire("late", "a.b"));
        } finally { resume.countDown(); branch.close(); }
    }

    @Test void failedBrokerStopRetainsLedgerAndShutdownCanBeRetried() {
        AtomicBoolean fail = new AtomicBoolean(true);
        var branch = KafkaTestBranch.builder().stop(container -> {
            if (fail.getAndSet(false)) throw new IllegalStateException("injected Docker stop failure");
            container.stop();
        }).start();
        try {
            var lease = branch.acquire("retained", "a.b");
            assertThrows(KafkaTestBranchException.class, branch::close);
            assertFalse(lease.isClosed());
            assertEquals(Set.of(lease.requestId()), branch.unresolvedRequestIds());
            assertThrows(KafkaTestBranchException.class, () -> branch.acquire("late", "a.b"));
            branch.close();
            assertTrue(lease.isClosed());
            assertTrue(branch.unresolvedRequestIds().isEmpty());
        } finally { branch.close(); }
    }

    private interface Interceptor { Object call(Method method, Object[] args, Admin delegate) throws Throwable; }
    private static Admin intercept(Admin delegate, Interceptor interceptor) {
        return (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(), new Class<?>[]{Admin.class},
                (proxy, method, args) -> interceptor.call(method, args, delegate));
    }
    private static Object invoke(Method method, Admin delegate, Object[] args) throws Throwable {
        try { return method.invoke(delegate, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    }
    private static Admin admin(KafkaWorkerLease lease) { return Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, lease.bootstrapServers())); }
    private static Uuid topicId(KafkaWorkerLease lease, String topic) throws Exception {
        return topicId(lease, topic, null);
    }
    private static Uuid topicId(KafkaWorkerLease lease, String topic, Uuid expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        try (Admin admin = admin(lease)) {
            while (System.nanoTime() < deadline) {
                try {
                    Uuid id = admin.describeTopics(List.of(topic)).allTopicNames().get(2, TimeUnit.SECONDS).get(topic).topicId();
                    if (expected == null || expected.equals(id)) return id;
                } catch (ExecutionException failure) {
                    if (!(failure.getCause() instanceof org.apache.kafka.common.errors.UnknownTopicOrPartitionException)) throw failure;
                }
                Thread.sleep(25);
            }
        }
        throw new AssertionError("Topic metadata did not propagate before deadline.");
    }
    private static void send(KafkaWorkerLease lease) throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, lease.bootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        try (var producer = new KafkaProducer<String, String>(props)) {
            producer.send(new ProducerRecord<>(lease.physicalTopic("a.b"), "key", "still-operational")).get(20, TimeUnit.SECONDS);
        }
    }
}
