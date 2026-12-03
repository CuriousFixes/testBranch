package io.curiousfixes.testbranch.maven;

import io.curiousfixes.testbranch.coordinator.PostgreSqlCoordinator;
import org.apache.maven.*;
import org.apache.maven.execution.MavenSession;
import java.nio.file.*;
import java.util.Properties;

/** One owner in the Maven JVM, spanning Surefire and Failsafe, including failing builds. */
public final class TestBranchLifecycleParticipant extends AbstractMavenLifecycleParticipant {
    private PostgreSqlCoordinator owner;
    private Thread shutdownHook;
    private Path result;
    private long startedMillis;
    @Override public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
        Properties properties = new Properties();
        properties.putAll(session.getTopLevelProject().getProperties());
        properties.putAll(session.getUserProperties());
        if (!Boolean.parseBoolean(properties.getProperty("testbranch.enabled", "false"))) return;
        try {
            if (!"cooperative".equals(properties.getProperty("testbranch.kafka.isolation", "cooperative")))
                throw new IllegalArgumentException("Kafka authentication/ACL isolation is unsupported; only cooperative namespaces are available.");
            if (!"dedicated-standalone".equals(properties.getProperty("testbranch.redis.mode", "dedicated-standalone")))
                throw new IllegalArgumentException("Redis Cluster/shared namespace modes are unsupported; use dedicated-standalone.");
            Path base = session.getTopLevelProject().getBasedir().toPath();
            Path baseline = base.resolve(properties.getProperty("testbranch.baseline", "src/test/resources/testbranch-baseline.sql"));
            var builder = PostgreSqlCoordinator.builder().baselineSql(Files.readString(baseline))
                    .redis(Boolean.parseBoolean(properties.getProperty("testbranch.redis", "false")));
            String topics = properties.getProperty("testbranch.kafka.topics", "");
            if (!topics.isBlank()) builder.kafkaTopics(topics.split(",", -1));
            owner = builder.start();
            startedMillis = System.currentTimeMillis();
            Path discovery = owner.writeDiscoveryFile();
            session.getUserProperties().setProperty("testbranch.discoveryFile", discovery.toString());
            session.getUserProperties().setProperty("testbranch.ownerPid", Long.toString(ProcessHandle.current().pid()));
            result = base.resolve("target/testbranch-results/" + owner.manifestDirectory().getFileName() + ".properties");
            session.getUserProperties().setProperty("testbranch.resultFile", result.toString());
            shutdownHook = new Thread(this::shutdown, "testbranch-maven-owner-shutdown");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        } catch (Exception failure) {
            if (owner != null) try { owner.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw new MavenExecutionException("Cannot start TestBranch Maven owner.", failure);
        }
    }
    @Override public void afterSessionEnd(MavenSession session) throws MavenExecutionException {
        if (owner == null) return;
        try { shutdown(); }
        catch (RuntimeException failure) { throw new MavenExecutionException("TestBranch owner cleanup failed.", failure); }
        finally {
            if (owner == null) try { Runtime.getRuntime().removeShutdownHook(shutdownHook); } catch (IllegalStateException ignored) { }
        }
    }
    private synchronized void shutdown() {
        if (owner == null) return;
        int cleanupAttempts = 1;
        try { owner.close(); }
        catch (RuntimeException first) {
            cleanupAttempts++;
            try { owner.close(); } catch (RuntimeException second) { second.addSuppressed(first); throw second; }
        }
        try {
            Properties summary = new Properties();
            summary.setProperty("ownerPid", Long.toString(ProcessHandle.current().pid()));
            summary.setProperty("manifestDirectory", owner.manifestDirectory().toString());
            summary.setProperty("runId", owner.manifestDirectory().getFileName().toString());
            summary.setProperty("startedMillis", Long.toString(startedMillis));
            summary.setProperty("closedMillis", Long.toString(System.currentTimeMillis()));
            summary.setProperty("cleanupAttempts", Integer.toString(cleanupAttempts));
            summary.setProperty("cleanup", "verified");
            Files.createDirectories(result.getParent());
            try (var output = Files.newOutputStream(result)) { summary.store(output, "TestBranch owner result (no credentials)"); }
        } catch (java.io.IOException failure) { throw new IllegalStateException("Cannot publish owner cleanup result.", failure); }
        owner = null;
    }
}
