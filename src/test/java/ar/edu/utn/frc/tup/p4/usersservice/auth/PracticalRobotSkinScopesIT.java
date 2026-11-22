package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.ServiceClientService;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The robot-skin bridge scopes of the Practical client: catalogue audiences, the V247 grant and issuance. */
class PracticalRobotSkinScopesIT extends AbstractIntegrationTest {

    private static final String PRACTICAL_CLIENT = "practical-challenge-service";
    private static final String ROADMAP_READ = "roadmap.robot-skins.read";
    private static final String ROADMAP_WRITE = "roadmap.robot-skins.write";
    private static final String MARKET_READ = "market.robot-skins.read";
    private static final String UNRELATED_SCOPE = "users.profile.read";
    private static final List<String> GRANTED = List.of(ROADMAP_READ, ROADMAP_WRITE, MARKET_READ);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ScopeCatalog scopeCatalog;

    @Autowired
    ServiceClientService service;

    @Autowired
    ServiceClientRepository repository;

    @Autowired
    PasswordEncoder encoder;

    @Test
    void the_scopes_are_in_the_closed_catalogue_for_their_owners() {
        assertThat(scopeCatalog.audienceFor(ROADMAP_READ)).isEqualTo("roadmap-service");
        assertThat(scopeCatalog.audienceFor(ROADMAP_WRITE)).isEqualTo("roadmap-service");
        assertThat(scopeCatalog.audienceFor(MARKET_READ)).isEqualTo("market-service");
    }

    @Test
    void the_migration_grants_the_three_scopes_once_and_keeps_the_rest_of_the_client() throws Exception {
        List<String> existing = jdbc.queryForList(
                "SELECT id FROM service_clients WHERE client_id = ? AND deleted_at IS NULL",
                String.class, PRACTICAL_CLIENT);
        String clientRowId = existing.isEmpty() ? UUID.randomUUID().toString() : existing.get(0);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO service_clients (id, client_id, secret_hash, created_at, updated_at) "
                            + "VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                    clientRowId, PRACTICAL_CLIENT, "$2a$12$fixturehashfixturehashfixturehashfixturehashfixtureha");
        }
        List<String> previousGrants = jdbc.queryForList(
                "SELECT scope FROM service_client_scopes WHERE service_client_id = ?", String.class, clientRowId);
        try {
            jdbc.update("INSERT IGNORE INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                    clientRowId, UNRELATED_SCOPE);
            for (String scope : GRANTED) {
                jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ? AND scope = ?",
                        clientRowId, scope);
            }
            String secretHashBefore = secretHashOf(clientRowId);

            runMigration();
            runMigration();

            for (String scope : GRANTED) {
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_client_scopes "
                        + "WHERE service_client_id = ? AND scope = ?", Integer.class, clientRowId, scope))
                        .as(scope).isEqualTo(1);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_client_scopes "
                    + "WHERE service_client_id = ? AND scope = ?", Integer.class, clientRowId, UNRELATED_SCOPE))
                    .isEqualTo(1);
            assertThat(secretHashOf(clientRowId)).isEqualTo(secretHashBefore);
        } finally {
            if (existing.isEmpty()) {
                jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ?", clientRowId);
                jdbc.update("DELETE FROM service_client_token_types WHERE service_client_id = ?", clientRowId);
                jdbc.update("DELETE FROM service_clients WHERE id = ?", clientRowId);
            } else {
                restoreGrants(clientRowId, previousGrants);
            }
        }
    }

    @Test
    void a_client_holding_the_scopes_gets_one_token_per_destination() throws Exception {
        String clientId = "robot-skin-bridge-" + UUID.randomUUID();
        String secret = "a-long-robot-skin-secret";
        repository.saveAndFlush(ServiceClient.create(clientId, encoder.encode(secret), "Robot skin bridge",
                Set.copyOf(GRANTED)));

        var roadmap = SignedJWT.parse(service.issueServiceToken(
                clientId, secret, ROADMAP_READ + " " + ROADMAP_WRITE, "roadmap-service")).getJWTClaimsSet();
        var market = SignedJWT.parse(service.issueServiceToken(
                clientId, secret, MARKET_READ, "market-service")).getJWTClaimsSet();

        assertThat(roadmap.getAudience()).containsExactly("roadmap-service");
        assertThat(roadmap.getStringClaim("type")).isEqualTo("service");
        assertThat(market.getAudience()).containsExactly("market-service");
        assertThat(market.getStringClaim("type")).isEqualTo("service");
    }

    private String secretHashOf(String clientRowId) {
        return jdbc.queryForObject("SELECT secret_hash FROM service_clients WHERE id = ?", String.class, clientRowId);
    }

    private void restoreGrants(String clientRowId, List<String> previousGrants) {
        jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ?", clientRowId);
        for (String scope : previousGrants) {
            jdbc.update("INSERT INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                    clientRowId, scope);
        }
    }

    private void runMigration() throws Exception {
        String script;
        try (InputStream in = getClass().getResourceAsStream(
                "/db/migration/V247__practical_robot_skins_scopes.sql")) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
