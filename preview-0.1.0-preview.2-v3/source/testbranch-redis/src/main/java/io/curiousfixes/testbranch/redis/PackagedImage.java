package io.curiousfixes.testbranch.redis;

import com.github.dockerjava.api.command.BuildImageResultCallback;
import org.testcontainers.DockerClientFactory;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Captures the build response's immutable ID; mutable tags never select a runtime image. */
final class PackagedImage {
    static String build() {
        return build("redis");
    }
    static String build(String family) {
        Path context = null;
        try (var input = PackagedImage.class.getResourceAsStream("/testbranch/images/" + family + "/Dockerfile")) {
            if (input == null) throw new IllegalStateException("Packaged Dockerfile is missing.");
            byte[] definition = input.readAllBytes();
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(definition));
            context = Files.createTempDirectory("testbranch-image-");
            Files.write(context.resolve("Dockerfile"), definition);
            try (var command = DockerClientFactory.instance().client().buildImageCmd(context.toFile())
                    .withTags(Set.of("testbranch/" + family + "-experimental:" + hash))
                    .withLabels(Map.of("io.curiousfixes.testbranch.image.source-sha256", hash))
                    .withRemove(true).withForcerm(true);
                 var callback = new BuildImageResultCallback()) {
                String id = command.exec(callback).awaitImageId(15, TimeUnit.MINUTES);
                if (id == null || !id.matches("(?:sha256:)?[a-f0-9]{12,64}"))
                    throw new IllegalStateException("Docker did not confirm an immutable built image ID.");
                var image = DockerClientFactory.instance().client().inspectImageCmd(id).exec();
                String fullId = image.getId();
                String prefix = id.startsWith("sha256:") ? id.substring(7) : id;
                if (!fullId.matches("sha256:[a-f0-9]{64}") || !fullId.substring(7).startsWith(prefix)
                        || !hash.equals(image.getConfig().getLabels().get("io.curiousfixes.testbranch.image.source-sha256")))
                    throw new IllegalStateException("Built image identity/fingerprint mismatch.");
                return fullId;
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Cannot build the packaged " + family + " image.", failure);
        } finally {
            if (context != null) {
                try { Files.deleteIfExists(context.resolve("Dockerfile")); Files.deleteIfExists(context); }
                catch (java.io.IOException cleanup) {
                    throw new IllegalStateException("Cannot remove the temporary Docker build context.", cleanup);
                }
            }
        }
    }
    private PackagedImage() { }
}
