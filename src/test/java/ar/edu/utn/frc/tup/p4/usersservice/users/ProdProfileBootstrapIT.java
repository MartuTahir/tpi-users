package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminBootstrap;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The prod profile against a real context and an empty database: exactly one
 * ADMIN with the configured email that must change its password, no second one
 * when the bootstrap runs again, and no API docs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
class ProdProfileBootstrapIT extends AbstractIntegrationTest {

    private static final String ADMIN_EMAIL = "prod-admin@example.org";

    // The environment variables the prod profile requires. The base class already
    // points the datasource, Redis and the JWT keys at the containers.
    @DynamicPropertySource
    static void prodEnvironment(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", MYSQL::getJdbcUrl);
        registry.add("DB_PASSWORD", MYSQL::getPassword);
        registry.add("REDIS_HOST", REDIS::getHost);
        registry.add("KAFKA_SERVERS", () -> "kafka.invalid:9092");
        registry.add("EUREKA_URL", () -> "http://eureka.invalid:8761/eureka/");
        registry.add("S3_ENDPOINT", () -> "http://s3.invalid:3900");
        registry.add("JWT_ACTIVE_KID", () -> "dev");
        registry.add("ADMIN_BOOTSTRAP_EMAIL", () -> ADMIN_EMAIL);
        registry.add("AUTHZ_SERVICE_CLIENT_SECRET", () -> "prod-test-service-secret");
        registry.add("PRIVACY_SEAL_KEY", () -> "c2VhbC1rZXktZm9yLXRlc3RzLTMyLWJ5dGVzLWxvbmch");
        registry.add("PRIVACY_LEGAJO_PEPPER", () -> "prod-test-pepper");
        // The object storage of this test does not exist; the rehydration is covered by LedgerRehydratorIT.
        registry.add("users.privacy.ledger.rehydrate-on-start", () -> "false");
        registry.add("users.bootstrap.enabled", () -> "true");
    }

    @LocalServerPort int port;
    @Autowired AdminBootstrap bootstrap;
    @Autowired UserRepository repo;
    @Autowired JdbcTemplate jdbc;

    /** ADMIN rows other test classes left active, with the status to put back. */
    private final Map<Object, String> foreignAdmins = new LinkedHashMap<>();

    // The database is shared by the whole suite and has no cleanup between classes,
    // so snapshot the ADMIN rows that exist, empty the table for this class and
    // restore exactly what was there afterwards.
    @BeforeEach
    void startFromAnEmptyAdminTable() {
        foreignAdmins.clear();
        jdbc.queryForList("SELECT id, account_status FROM users WHERE role = 'ADMIN' AND deleted_at IS NULL")
                .forEach(row -> foreignAdmins.put(row.get("id"), String.valueOf(row.get("account_status"))));
        deactivateActiveAdmins();
    }

    @AfterEach
    void restoreTheAdminTable() {
        deactivateActiveAdmins();
        foreignAdmins.forEach((id, status) -> jdbc.update(
                "UPDATE users SET account_status = ?, deleted_at = NULL WHERE id = ?", status, id));
    }

    @Test
    void runningTheBootstrapTwiceLeavesExactlyOneAdmin() {
        bootstrap.run(null);
        bootstrap.run(null);

        List<User> admins = repo.findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List.of(Role.ADMIN));
        assertThat(admins).hasSize(1);
        assertThat(admins.getFirst().getEmail()).isEqualTo(ADMIN_EMAIL);
        assertThat(admins.getFirst().mustChangePassword()).isTrue();
    }

    private void deactivateActiveAdmins() {
        List<User> admins = repo.findByRoleInAndDeletedAtIsNullOrderByCreatedAtDesc(List.of(Role.ADMIN));
        admins.forEach(User::deactivate);
        repo.saveAllAndFlush(admins);
    }

    @Test
    void apiDocsAreNotServed() throws IOException, InterruptedException {
        for (String path : List.of("/api/users/public/v3/api-docs", "/api/users/public/docs",
                "/api/users/public/swagger-ui/index.html")) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(404);
        }
    }
}
