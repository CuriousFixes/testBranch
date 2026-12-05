package io.curiousfixes.testbranch.coordinator;

import java.io.IOException;
import java.nio.file.Path;

/** Coordinator facade over the shared owner-private storage implementation. */
final class PrivateFiles {
    static Path runDirectory(Path base) throws IOException {
        return io.curiousfixes.testbranch.core.internal.PrivateFiles.runDirectory(base);
    }
    static Path contained(Path directory, String file) throws IOException {
        return io.curiousfixes.testbranch.core.internal.PrivateFiles.contained(directory, file);
    }
    static void writeAtomic(Path target, String content) throws IOException {
        io.curiousfixes.testbranch.core.internal.PrivateFiles.writeAtomic(target, content);
    }
    private PrivateFiles() { }
}
