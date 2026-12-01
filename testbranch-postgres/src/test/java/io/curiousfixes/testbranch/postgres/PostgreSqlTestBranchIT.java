package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgreSqlTestBranchIT {
    private static final String BASELINE_SQL = """
            CREATE TABLE account (
                id integer PRIMARY KEY,
                value text NOT NULL
            );
            INSERT INTO account(id, value) VALUES (1, 'baseline');
            """;

    private PostgreSqlTestBranch branch;

    @BeforeAll
    void start() {
        branch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(20))
                .maximumPoolSize(4)
                .start();
        branch.initializeBaseline(BASELINE_SQL);
    }

    @AfterAll
    void stop() {
        if (branch != null) {
            branch.close();
        }
    }

    @Test
    void preservesBaselineSchemaAndSeedDataAcrossWorkers() throws Exception {
        try (PostgreSqlWorkerLease first = branch.acquire("baseline-first");
             PostgreSqlWorkerLease second = branch.acquire("baseline-second")) {
            assertEquals("baseline", readValue(first, 1));
            assertEquals("baseline", readValue(second, 1));
        }
    }

    @Test
    void committedStateIsIndependentBetweenWorkers() throws Exception {
        try (PostgreSqlWorkerLease first = branch.acquire("committed-first");
             PostgreSqlWorkerLease second = branch.acquire("committed-second")) {
            try (Connection connection = first.dataSource().getConnection()) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE account SET value = 'first-commit' WHERE id = 1");
                }
                connection.commit();
            }

            assertEquals("first-commit", readValue(first, 1));
            assertEquals("baseline", readValue(second, 1));

            try (Connection connection = second.dataSource().getConnection()) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE account SET value = 'second-commit' WHERE id = 1");
                }
                connection.commit();
            }

            assertEquals("second-commit", readValue(second, 1));
            assertEquals("first-commit", readValue(first, 1));
        }
    }

    @Test
    void provisionsWorkersConcurrentlyWithUniqueNames() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<PostgreSqlWorkerLease>> futures = new ArrayList<>();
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

            List<String> databaseNames = new ArrayList<>();
            List<String> roleNames = new ArrayList<>();
            List<PostgreSqlWorkerLease> leases = new ArrayList<>();
            for (Future<PostgreSqlWorkerLease> future : futures) {
                PostgreSqlWorkerLease lease = future.get(20, TimeUnit.SECONDS);
                leases.add(lease);
                databaseNames.add(lease.databaseName());
                roleNames.add(lease.roleName());
            }

            assertEquals(8, databaseNames.stream().distinct().count());
            assertEquals(8, roleNames.stream().distinct().count());
            leases.forEach(PostgreSqlWorkerLease::close);
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void identicalPrimaryKeysRemainIndependent() throws Exception {
        try (PostgreSqlWorkerLease first = branch.acquire("same-key-a");
             PostgreSqlWorkerLease second = branch.acquire("same-key-b")) {
            try (Connection connection = first.dataSource().getConnection();
                 Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE account SET value = 'value-a' WHERE id = 1");
            }
            try (Connection connection = second.dataSource().getConnection();
                 Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE account SET value = 'value-b' WHERE id = 1");
            }

            assertEquals("value-a", readValue(first, 1));
            assertEquals("value-b", readValue(second, 1));
        }
    }

    @Test
    void concurrentCommittedTransactionsDoNotLeak() throws Exception {
        try (PostgreSqlWorkerLease first = branch.acquire("tx-a");
             PostgreSqlWorkerLease second = branch.acquire("tx-b")) {
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Callable<Void> update = () -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return null;
                };
                Future<Void> firstFuture = executor.submit(() -> {
                    update.call();
                    try (Connection connection = first.dataSource().getConnection()) {
                        connection.setAutoCommit(false);
                        try (Statement statement = connection.createStatement()) {
                            statement.executeUpdate("UPDATE account SET value = 'tx-a' WHERE id = 1");
                        }
                        connection.commit();
                    }
                    return null;
                });
                Future<Void> secondFuture = executor.submit(() -> {
                    update.call();
                    try (Connection connection = second.dataSource().getConnection()) {
                        connection.setAutoCommit(false);
                        try (Statement statement = connection.createStatement()) {
                            statement.executeUpdate("UPDATE account SET value = 'tx-b' WHERE id = 1");
                        }
                        connection.commit();
                    }
                    return null;
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                firstFuture.get(20, TimeUnit.SECONDS);
                secondFuture.get(20, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            }

            assertEquals("tx-a", readValue(first, 1));
            assertEquals("tx-b", readValue(second, 1));
        }
    }

    @Test
    void poolLifecycleClosesAndCanBeReusedBeforeLeaseClose() throws Exception {
        PostgreSqlWorkerLease lease = branch.acquire("pool-lifecycle");
        for (int index = 0; index < 20; index++) {
            try (Connection connection = lease.dataSource().getConnection()) {
                assertTrue(connection.isValid(2));
            }
        }
        lease.close();
        assertTrue(lease.isClosed() || lease.dataSource().isClosed());
    }

    @Test
    void concurrentBaselineInitializationRejectsDuplicateInitialization() throws Exception {
        PostgreSqlTestBranch isolated = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(20))
                .start();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                isolated.initializeBaseline(BASELINE_SQL);
                return null;
            });
            Future<?> second = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                isolated.initializeBaseline(BASELINE_SQL);
                return null;
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int successes = 0;
            int rejections = 0;
            for (Future<?> future : List.of(first, second)) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                    successes++;
                } catch (java.util.concurrent.ExecutionException exception) {
                    assertTrue(exception.getCause() instanceof PostgreSqlTestBranchException);
                    rejections++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, rejections);
            try (PostgreSqlWorkerLease lease = isolated.acquire("after-concurrent-baseline")) {
                assertEquals("baseline", readValue(lease, 1));
            }
        } finally {
            isolated.close();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void repeatedCleanupIsIdempotentAndForeignLeaseCannotDeleteOwnedResource() throws Exception {
        PostgreSqlWorkerLease owned = branch.acquire("repeat-cleanup");
        PostgreSqlWorkerLease other = branch.acquire("repeat-cleanup-other");

        owned.close();
        owned.close();

        try (PostgreSqlTestBranch foreignOwner = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(20))
                .start()) {
            foreignOwner.initializeBaseline(BASELINE_SQL);
            try (PostgreSqlWorkerLease foreign = foreignOwner.acquire("foreign-owner-lease")) {
                branch.closeLease(foreign);
                assertTrue(foreignOwner.databaseExistsForTest(foreign.databaseName()));
                assertTrue(foreign.dataSource().getConnection().isValid(2));
            }
        }

        assertEquals("baseline", readValue(other, 1));
        other.close();
        assertFalse(branch.databaseExistsForTest(owned.databaseName()));
    }

    @Test
    void resourceNamesAreCollisionResistantAcrossRepeatedWorkers() throws Exception {
        List<String> names = new ArrayList<>();
        List<PostgreSqlWorkerLease> leases = new ArrayList<>();
        try {
            for (int index = 0; index < 12; index++) {
                PostgreSqlWorkerLease lease = branch.acquire("collision-worker");
                leases.add(lease);
                names.add(lease.databaseName());
            }
            assertEquals(12, names.stream().distinct().count());
        } finally {
            leases.forEach(PostgreSqlWorkerLease::close);
        }
    }

    @Test
    void generatedRoleCollisionDoesNotDeleteExistingWorkerResources() throws Exception {
        List<String> suffixes = List.of("1111111111", "1111111111", "2222222222");
        AtomicInteger suffixIndex = new AtomicInteger();
        try (PostgreSqlTestBranch collisionBranch = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(20))
                .resourceSuffixSupplier(() -> suffixes.get(suffixIndex.getAndIncrement()))
                .start()) {
            collisionBranch.initializeBaseline(BASELINE_SQL);
            try (PostgreSqlWorkerLease first = collisionBranch.acquire("forced-collision");
                 PostgreSqlWorkerLease second = collisionBranch.acquire("forced-collision")) {
                assertNotEquals(first.databaseName(), second.databaseName());
                assertTrue(collisionBranch.databaseExistsForTest(first.databaseName()));
                assertEquals("baseline", readValue(first, 1));
                assertEquals("baseline", readValue(second, 1));
            }
        }
    }

    @Test
    void closingLeaseTerminatesItsActiveConnectionsWithoutClosingSurvivor() throws Exception {
        PostgreSqlWorkerLease target = branch.acquire("active-close-target");
        PostgreSqlWorkerLease survivor = branch.acquire("active-close-survivor");
        Connection active = target.dataSource().getConnection();
        try {
            target.close();
            assertFalse(active.isValid(2));
            assertEquals("baseline", readValue(survivor, 1));
            assertFalse(branch.databaseExistsForTest(target.databaseName()));
        } finally {
            active.close();
            survivor.close();
        }
    }

    @Test
    void workerRoleCannotUseAnotherWorkerDatabase() throws Exception {
        try (PostgreSqlWorkerLease first = branch.acquire("role-a");
             PostgreSqlWorkerLease second = branch.acquire("role-b")) {
            assertNotEquals(first.roleName(), second.roleName());
            assertNotEquals(first.databaseName(), second.databaseName());

            java.util.Properties properties = new java.util.Properties();
            properties.setProperty("user", first.roleName());
            properties.setProperty("password", "incorrect-password");

            assertThrows(Exception.class, () -> java.sql.DriverManager.getConnection(
                    second.jdbcUrl().replace(second.databaseName(), branch.baselineDatabaseName()),
                    properties));

            String actualPassword = first.dataSource().getPassword();
            properties.setProperty("password", actualPassword);
            assertThrows(java.sql.SQLException.class, () -> java.sql.DriverManager.getConnection(
                    second.jdbcUrl(), properties));
        }
    }

    @Test
    void failedBaselineInitializationLeavesNoProvisionableBaseline() {
        try (PostgreSqlTestBranch failed = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(10))
                .shutdownTimeout(Duration.ofSeconds(10))
                .start()) {
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> failed.initializeBaseline("CREATE TABLE broken (id integer;"));
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> failed.acquire("must-not-provision"));
        }
    }

    @Test
    void baselineNameCollisionNeverDropsExistingAdministrativeDatabase() {
        try (PostgreSqlTestBranch collided = PostgreSqlTestBranch.builder()
                .baselineDatabaseName("postgres")
                .operationTimeout(Duration.ofSeconds(10))
                .shutdownTimeout(Duration.ofSeconds(10))
                .start()) {
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> collided.initializeBaseline(BASELINE_SQL));
            assertTrue(collided.databaseExistsForTest("postgres"));
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> collided.acquire("must-not-clone-admin-database"));
        }
    }

    @Test
    void concurrentProvisioningAndCleanupPreserveUnrelatedWorker() throws Exception {
        PostgreSqlWorkerLease survivor = branch.acquire("cleanup-survivor");
        ExecutorService executor = Executors.newFixedThreadPool(6);
        CountDownLatch ready = new CountDownLatch(6);
        CountDownLatch start = new CountDownLatch(1);
        List<PostgreSqlWorkerLease> temporary = new ArrayList<>();
        try {
            List<Future<PostgreSqlWorkerLease>> futures = new ArrayList<>();
            for (int index = 0; index < 6; index++) {
                int workerIndex = index;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return branch.acquire("cleanup-race-" + workerIndex);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<PostgreSqlWorkerLease> future : futures) {
                temporary.add(future.get(20, TimeUnit.SECONDS));
            }

            ExecutorService cleanup = Executors.newFixedThreadPool(6);
            try {
                CountDownLatch cleanupStart = new CountDownLatch(1);
                List<Future<?>> cleanupFutures = new ArrayList<>();
                for (PostgreSqlWorkerLease lease : temporary) {
                    cleanupFutures.add(cleanup.submit(() -> {
                        cleanupStart.await(5, TimeUnit.SECONDS);
                        lease.close();
                        return null;
                    }));
                }
                cleanupStart.countDown();
                for (Future<?> future : cleanupFutures) {
                    future.get(20, TimeUnit.SECONDS);
                }
            } finally {
                cleanup.shutdownNow();
                assertTrue(cleanup.awaitTermination(5, TimeUnit.SECONDS));
            }

            assertEquals("baseline", readValue(survivor, 1));
        } finally {
            temporary.forEach(PostgreSqlWorkerLease::close);
            survivor.close();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void shutdownRejectsNewWorkersAndWaitsForProvisioning() throws Exception {
        PostgreSqlTestBranch isolated = PostgreSqlTestBranch.builder()
                .operationTimeout(Duration.ofSeconds(20))
                .shutdownTimeout(Duration.ofSeconds(20))
                .start();
        isolated.initializeBaseline(BASELINE_SQL);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<PostgreSqlWorkerLease> future;
        try {
            future = executor.submit(() -> isolated.acquire("shutdown-in-progress"));
            assertTrue(isolated.awaitActiveProvisioning(Duration.ofSeconds(10)));
            isolated.close();
            assertThrows(PostgreSqlTestBranchException.class,
                    () -> isolated.acquire("created-after-shutdown"));

            try {
                PostgreSqlWorkerLease lease = future.get(20, TimeUnit.SECONDS);
                lease.close();
            } catch (java.util.concurrent.ExecutionException exception) {
                assertTrue(exception.getCause() instanceof PostgreSqlTestBranchException);
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static String readValue(PostgreSqlWorkerLease lease, int id) throws Exception {
        try (Connection connection = lease.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT value FROM account WHERE id = " + id)) {
            assertTrue(resultSet.next());
            return resultSet.getString(1);
        }
    }

}
