package io.curiousfixes.testbranch.coordinator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolTest {
    @TempDir Path temp;
    @Test void maintainedJsonRoundTripsControlCharactersAndRejectsAmbiguousInput() throws Exception {
        var input = new Protocol.Acquire("request", "quote\" slash\\ comma, newline\n tab\t unicode\u20ac", 1, 2);
        assertEquals(input, Protocol.decode(Protocol.encode(input).getBytes(StandardCharsets.UTF_8), Protocol.Acquire.class));
        for (String invalid : List.of("{\"requestId\":\"a\",\"requestId\":\"b\"}", "{} {}",
                "{\"processId\":\"123\"}", "{\"processId\":null}", "{\"unknown\":1}"))
            assertThrows(Exception.class, () -> Protocol.decode(invalid.getBytes(StandardCharsets.UTF_8), Protocol.Acquire.class));
        assertThrows(Exception.class, () -> Protocol.decode(new byte[]{'{', '"', (byte) 0xff, '"', ':', '1', '}'}, Protocol.Acquire.class));
    }
    @Test void runDirectoriesAndCredentialFilesAreExplicitlyPrivateAndPathsContained() throws Exception {
        Path one = PrivateFiles.runDirectory(temp), two = PrivateFiles.runDirectory(temp);
        assertNotEquals(one, two);
        Path file = PrivateFiles.contained(one, "coordinator.json");
        PrivateFiles.writeAtomic(file, "secret");
        assertEquals("secret", Files.readString(file));
        assertThrows(Exception.class, () -> PrivateFiles.contained(one, "../escape.json"));
        var posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), posix.readAttributes().permissions());
            assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(one));
        } else {
            var acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
            assertNotNull(acl);
            assertEquals(1, acl.getAcl().stream().filter(e -> e.type() == AclEntryType.ALLOW).count());
        }
    }
    @Test void credentialBearingLeaseDoesNotExposeSecretsInToString() {
        var lease = new RemoteWorkerLease("id", "worker", "db", "role", "jdbc", "user", "SECRET_PASSWORD", "SECRET_TOKEN", 1, 2, 3);
        assertFalse(lease.toString().contains("SECRET"));
        assertThrows(IllegalArgumentException.class, () -> new CoordinatorClient("https://example.com", "secret"));
    }
}
