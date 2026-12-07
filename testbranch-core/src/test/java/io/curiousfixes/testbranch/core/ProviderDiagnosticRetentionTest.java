package io.curiousfixes.testbranch.core;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

/** The child changes user.home in its own VM only; no global test property or production evidence is changed. */
class ProviderDiagnosticRetentionTest {
    @Test void repeatedPublicDiagnosticWritesHaveBoundedStorageAndRetainFirstAndLatest() throws Exception {
        Path directory = Files.createTempDirectory(Path.of("target"), "provider-retention-").toAbsolutePath();
        Path source = directory.resolve("ProviderRetentionFixture.java");
        Files.writeString(source, """
                import io.curiousfixes.testbranch.core.internal.DiagnosticEvidence;
                import java.nio.file.*;
                import java.util.*;
                class ProviderRetentionFixture {
                    public static void main(String[] args) throws Exception {
                        for (int i=0;i<500;i++) {
                            Path index=DiagnosticEvidence.write("retention-control", new java.sql.SQLException("failure-number-"+i,"08006"),
                                    Map.of("operation","controlled-write"), List.of());
                            var properties=new Properties(); try(var reader=Files.newBufferedReader(index)){properties.load(reader);}
                            String payload=Files.readString(index.getParent().resolve(properties.getProperty("exceptionFile")));
                            String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                            if(!hash.equals(properties.getProperty("exceptionSha256")))throw new AssertionError("Published pair is inconsistent");
                        }
                        Path home=Path.of(System.getProperty("user.home"));
                        List<Path> files;try(var paths=Files.walk(home)){files=paths.filter(Files::isRegularFile).toList();}
                        if(files.size()>8)throw new AssertionError("Unbounded diagnostic files: "+files.size());
                        long bytes=0;boolean latestCount=false;
                        for(Path file:files){bytes+=Files.size(file);if(file.getFileName().toString().equals("failure.properties")){
                            var p=new Properties();try(var reader=Files.newBufferedReader(file)){p.load(reader);}
                            if("500".equals(p.getProperty("failureCount"))&&"498".equals(p.getProperty("omittedFailureCount")))latestCount=true;
                        }}
                        if(!latestCount||bytes>((Number)DiagnosticEvidence.status().get("maxStorageBytes")).longValue())throw new AssertionError("Missing omission count or storage limit exceeded");
                        var text=new StringBuilder();for(Path file:files)text.append(Files.readString(file));
                        if(!text.toString().contains("failure-number-0")||!text.toString().contains("failure-number-499"))throw new AssertionError("First/latest failure evidence missing");
                        System.out.println("Verified 500 diagnostic writes and "+files.size()+" retained files");
                    }
                }
                """);
        Path log = directory.resolve("child.log");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(java, "-Xmx128m", "-Duser.home=" + directory.resolve("private-home"),
                "--class-path", System.getProperty("java.class.path"), source.toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean finished = process.waitFor(120, TimeUnit.SECONDS);
        if (!finished) { process.destroyForcibly(); assertTrue(process.waitFor(10, TimeUnit.SECONDS)); }
        assertTrue(finished, "Owned diagnostic fixture exceeded its bound; evidence retained at " + directory);
        assertEquals(0, process.exitValue(), Files.readString(log) + "; evidence retained at " + directory);
    }
}
