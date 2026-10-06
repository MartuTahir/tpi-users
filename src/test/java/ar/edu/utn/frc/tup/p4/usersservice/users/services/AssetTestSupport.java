package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Shared fixtures for asset service tests. */
final class AssetTestSupport {

    private AssetTestSupport() { }

    static StorageProperties storage() {
        return new StorageProperties("http://garage:3900", "http://public:3900", "garage",
                "users-assets", "access", "secret");
    }

    static StorageProperties unconfiguredStorage() {
        return new StorageProperties("http://garage:3900", "http://public:3900", "garage",
                "users-assets", "", "");
    }

    static AssetProperties props(Path tempDir, long maxSize, int slots) {
        return new AssetProperties(true, "users-assets", "http://garage:3900", maxSize,
                List.of("image/jpeg", "image/png", "image/webp", "model/gltf-binary"),
                Duration.ofMinutes(1), slots, tempDir.toString(), Duration.ofHours(24),
                true, 500, Duration.ofSeconds(30));
    }
}
