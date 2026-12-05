package io.curiousfixes.testbranch.core.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/** Create private storage before writing any bootstrap secret; fail closed on unsupported filesystems. */
public final class PrivateFiles {
    public static Path runDirectory(Path base) throws IOException {
        Path root = base.toAbsolutePath().normalize();
        Files.createDirectories(root);
        for (Path ancestor = root; ancestor != null; ancestor = ancestor.getParent())
            if (Files.isSymbolicLink(ancestor)) throw new IOException("Manifest ancestors must not be symbolic links.");
        UserPrincipal current = root.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        if (!Files.getOwner(root, LinkOption.NOFOLLOW_LINKS).equals(current))
            throw new IOException("Manifest root must be owned by the current account.");
        restrict(root, true);
        Path directory;
        if (Files.getFileStore(root).supportsFileAttributeView(PosixFileAttributeView.class)) {
            directory = Files.createTempDirectory(root, "run-", PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        } else {
            directory = Files.createTempDirectory(root, "run-");
        }
        restrict(directory, true);
        return directory;
    }
    public static void restrict(Path path, boolean directory) throws IOException {
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (posix != null) {
            var permissions = PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------");
            posix.setPermissions(permissions);
            if (!posix.readAttributes().permissions().equals(permissions)) throw new IOException("Private permissions were not applied.");
            return;
        }
        var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (acl == null) throw new IOException("Filesystem cannot enforce private coordinator storage.");
        UserPrincipal user = path.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        var builder = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(user)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if (directory) builder.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT);
        acl.setAcl(List.of(builder.build()));
        if (acl.getAcl().stream().anyMatch(entry -> entry.type() == AclEntryType.ALLOW && !entry.principal().equals(user)))
            throw new IOException("Coordinator ACL grants access to another principal.");
    }
    public static Path contained(Path directory, String file) throws IOException {
        Path target = directory.resolve(file).toAbsolutePath().normalize();
        if (!target.getParent().equals(directory.toAbsolutePath().normalize()) || Files.isSymbolicLink(target))
            throw new IOException("Manifest path escapes run directory or is a symbolic link.");
        return target;
    }
    public static void writeAtomic(Path target, String content) throws IOException {
        Path parent = target.getParent();
        contained(parent, target.getFileName().toString());
        Path temp;
        if (Files.getFileStore(parent).supportsFileAttributeView(PosixFileAttributeView.class)) {
            temp = Files.createTempFile(parent, ".write-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else temp = Files.createTempFile(parent, ".write-", ".tmp");
        try {
            restrict(temp, false);
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
    private PrivateFiles() { }
}
