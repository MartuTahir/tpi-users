package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.redis.testcontainers.RedisContainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises startup runners together, before either administrator has a pack. */
@SpringBootTest
@ActiveProfiles("test")
class BootstrapPackOrderIT {

    private static final UUID TUP = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.4"))
            .withDatabaseName("users")
            .withTmpFs(Map.of("/var/lib/mysql", "rw"))
            .withStartupTimeout(Duration.ofMinutes(3))
            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci",
                    "--default-time-zone=+00:00", "--max-connections=500",
                    "--log-bin-trust-function-creators=1");
    private static final RedisContainer REDIS = new RedisContainer(DockerImageName.parse("redis:7-alpine"));
    private static final Path KEYS;

    static {
        MYSQL.start();
        REDIS.start();
        try {
            KEYS = Files.createTempDirectory("tpi-bootstrap-test-keys");
            Path jwks = Files.createDirectories(KEYS.resolve("jwks"));
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            writePem(KEYS.resolve("jwt-private.pem"), "PRIVATE KEY", pair.getPrivate().getEncoded());
            writePem(jwks.resolve("dev.pem"), "PUBLIC KEY", pair.getPublic().getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("Could not prepare the bootstrap test RS256 keys", e);
        }
    }

    @Autowired UserRepository users;
    @Autowired UserPackAssignmentRepository assignments;

    @DynamicPropertySource
    static void bootstrapWithAnIsolatedDatabase(DynamicPropertyRegistry registry) {
        registry.add("users.jwt.private-key-path", () -> KEYS.resolve("jwt-private.pem").toString());
        registry.add("users.jwt.public-keys-dir", () -> KEYS.resolve("jwks").toString());
        registry.add("users.jwt.active-kid", () -> "dev");
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("users.outbox.poller-enabled", () -> "false");
        registry.add("users.courses.reconcile-enabled", () -> "false");
        registry.add("users.kafka.listener-auto-startup", () -> "false");
        registry.add("users.bootstrap.enabled", () -> "true");
        registry.add("users.bootstrap.email", () -> "bootstrap-platform-order@example.org");
        registry.add("users.bootstrap.password", () -> "Bootstrap-Order-Password-123!");
        registry.add("users.bootstrap.tup-admin.email", () -> "bootstrap-tup-order@example.org");
        registry.add("users.bootstrap.tup-admin.password", () -> "Bootstrap-Order-Password-123!");
    }

    private static void writePem(Path path, String label, byte[] der) throws IOException {
        String body = Base64.getMimeEncoder(64, System.lineSeparator().getBytes())
                .encodeToString(der);
        Files.writeString(path, "-----BEGIN " + label + "-----" + System.lineSeparator()
                + body + System.lineSeparator()
                + "-----END " + label + "-----" + System.lineSeparator());
    }

    @Test
    void startupCreatesPlatformAndTupAdministratorsWithTheirPacks() {
        var platform = users.findByOrganizationIdAndEmailAndDeletedAtIsNull(
                null, "bootstrap-platform-order@example.org").orElseThrow();
        var tup = users.findByOrganizationIdAndEmailAndDeletedAtIsNull(
                TUP, "bootstrap-tup-order@example.org").orElseThrow();

        assertThat(platform.getOrganizationId()).isNull();
        assertThat(tup.getOrganizationId()).isEqualTo(TUP);
        assertThat(assignments.findByUserId(platform.getId())).hasSize(1);
        assertThat(assignments.findByUserId(tup.getId())).hasSize(1);
    }
}
