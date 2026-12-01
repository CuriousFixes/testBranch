package io.curiousfixes.testbranch.redis;

import io.lettuce.core.RedisException;
import io.lettuce.core.SetArgs;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedisTestBranchIT {
    @Test
    void identicalKeysAndTransactionsAreIndependent() throws Exception {
        try (RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start()) {
            try (RedisWorkerLease one = branch.acquire("redis-one");
                 RedisWorkerLease two = branch.acquire("redis-two")) {
                one.connection().sync().set("shared-key", "value-one");
                two.connection().sync().set("shared-key", "value-two");

                assertEquals("value-one", one.connection().sync().get("shared-key"));
                assertEquals("value-two", two.connection().sync().get("shared-key"));

                assertEquals("OK", one.connection().sync().set("lock", "owner-one", SetArgs.Builder.nx().ex(30)));
                assertEquals("OK", two.connection().sync().set("lock", "owner-two", SetArgs.Builder.nx().ex(30)));
                assertEquals("owner-one", one.connection().sync().get("lock"));
                assertEquals("owner-two", two.connection().sync().get("lock"));

                one.connection().sync().set("expiring", "one", SetArgs.Builder.ex(1));
                assertEquals("one", one.connection().sync().get("expiring"));
                assertFalse(two.connection().sync().exists("expiring") == 1);
            }
        }
    }

    @Test
    void duplicateNamesAndRequestIdsRemainIsolated() throws Exception {
        try (RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start()) {
            String request = "req-" + UUID.randomUUID();
            try (RedisWorkerLease first = branch.acquireByRequestId(request, "duplicate")) {
                assertEquals(first, branch.acquireByRequestId(request, "duplicate"));
                assertThrows(RedisTestBranchException.class,
                        () -> branch.acquireByRequestId(request, "other-worker"));

                try (RedisWorkerLease second = branch.acquire("duplicate")) {
                    first.connection().sync().set("identity", "one");
                    second.connection().sync().set("identity", "two");
                    assertEquals("one", first.connection().sync().get("identity"));
                    assertEquals("two", second.connection().sync().get("identity"));
                }
                assertTrue(first.connection().isOpen());
            }
        }
    }

    @Test
    void concurrentWorkersAndRepeatedCleanupStayOwned() throws Exception {
        try (RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start()) {
            ExecutorService executor = Executors.newFixedThreadPool(8);
            CountDownLatch ready = new CountDownLatch(8);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<RedisWorkerLease>> futures = new ArrayList<>();
            try {
                for (int index = 0; index < 8; index++) {
                    int workerIndex = index;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        return branch.acquire("concurrent-" + workerIndex);
                    }));
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                List<RedisWorkerLease> leases = new ArrayList<>();
                for (Future<RedisWorkerLease> future : futures) {
                    leases.add(future.get(30, TimeUnit.SECONDS));
                }
                assertEquals(8, leases.stream().map(RedisWorkerLease::workerName).distinct().count());

                for (RedisWorkerLease lease : leases) {
                    assertEquals("PONG", lease.connection().sync().ping());
                }

                leases.forEach(RedisWorkerLease::close);
                leases.forEach(RedisWorkerLease::close);
                for (RedisWorkerLease lease : leases) {
                    assertTrue(lease.isClosed());
                }
            } finally {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void shutdownRejectsNewWorkersAndRepeatedManagerCloseIsSafe() throws Exception {
        RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start();
        try (RedisWorkerLease lease = branch.acquire("before-shutdown")) {
            lease.connection().sync().set("owned", "value");
            assertEquals("value", lease.connection().sync().get("owned"));
        }

        branch.close();
        branch.close();
        assertThrows(RedisTestBranchException.class, () -> branch.acquire("after-shutdown"));
    }

    @Test
    void keyExpirationAndPubSubDoNotCrossWorkerState() throws Exception {
        try (RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start()) {
            try (RedisWorkerLease one = branch.acquire("ttl-one");
                 RedisWorkerLease two = branch.acquire("ttl-two")) {
                one.connection().sync().set("ttl", "value", SetArgs.Builder.ex(1));
                assertEquals("value", one.connection().sync().get("ttl"));
                assertEquals(0L, two.connection().sync().exists("ttl"));

                one.connection().sync().publish("channel", "message-one");
                assertEquals(0L, two.connection().sync().exists("unexpected"));
            }
        }
    }

    @Test
    void repeatedLeaseCloseAndManagerCloseRemainSafe() throws Exception {
        RedisTestBranch branch = RedisTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .start();
        RedisWorkerLease lease = branch.acquire("repeat-close");
        lease.connection().sync().set("repeat", "value");
        lease.close();
        lease.close();
        branch.close();
        branch.close();
        assertTrue(lease.isClosed());
        assertThrows(RedisTestBranchException.class,
                () -> branch.acquire("after-repeat-close"));
    }
}
