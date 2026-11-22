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

/** The robot-skin scopes of the Practical and Roadmap clients: catalogue audiences, the V247/V248 grants and issuance. */
class RobotSkinScopesIT extends AbstractIntegrationTest {

    private static final String PRACTICAL_CLIENT = "practical-challenge-service";
    private static final String ROADMAP_CLIENT = "roadmap-service";
    private static final String ROADMAP_READ = "roadmap.robot-skins.read";
    private static final String ROADMAP_WRITE = "roadmap.robot-skins.write";
    private static final String MARKET_READ = "market.robot-skins.read";
    private static final String UNRELATED_SCOPE = "users.profile.read";
    private static final List<String> PRACTICAL_GRANTS = List.of(ROADMAP_READ, ROADMAP_WRITE, MARKET_READ);
    private static final List<String> ROADMAP_GRANTS = List.of(MARKET_READ);
    private static final String SECRET = "a-long-robot-skin-secret";
    private static final String PRACTICAL_MIGRATION = "/db/migration/V247__practical_robot_skins_scopes.sql";
    private static final String ROADMAP_MIGRATION = "/db/migration/V248__roadmap_market_robot_skins_scope.sql";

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
    void v247_grants_the_practical_client_its_three_scopes_once() throws Exception {
        assertMigrationGrantsInPlace(PRACTICAL_MIGRATION, PRACTICAL_CLIENT, PRACTICAL_GRANTS);
    }

    @Test
    void v248_grants_the_roadmap_client_the_market_read_once() throws Exception {
        assertMigrationGrantsInPlace(ROADMAP_MIGRATION, ROADMAP_CLIENT, ROADMAP_GRANTS);
    }

    @Test
    void the_practical_grants_issue_one_token_per_destination() throws Exception {
        String clientId = clientHolding(PRACTICAL_GRANTS);

        var roadmap = SignedJWT.parse(service.issueServiceToken(
                clientId, SECRET, ROADMAP_READ + " " + ROADMAP_WRITE, "roadmap-service")).getJWTClaimsSet();
        var market = SignedJWT.parse(service.issueServiceToken(
                clientId, SECRET, MARKET_READ, "market-service")).getJWTClaimsSet();

        assertThat(roadmap.getAudience()).containsExactly("roadmap-service");
        assertThat(roadmap.getStringClaim("type")).isEqualTo("service");
        assertThat(market.getAudience()).containsExactly("market-service");
        assertThat(market.getStringClaim("type")).isEqualTo("service");
    }

    @Test
    void the_roadmap_grant_issues_a_market_token() throws Exception {
        String clientId = clientHolding(ROADMAP_GRANTS);

        var market = SignedJWT.parse(service.issueServiceToken(
                clientId, SECRET, MARKET_READ, "market-service")).getJWTClaimsSet();

        assertThat(market.getAudience()).containsExactly("market-service");
        assertThat(market.getStringClaim("type")).isEqualTo("service");
    }

    private String clientHolding(List<String> scopes) {
        String clientId = "robot-skin-client-" + UUID.randomUUID();
        repository.saveAndFlush(ServiceClient.create(clientId, encoder.encode(SECRET), "Robot skin client",
                Set.copyOf(scopes)));
        return clientId;
    }

    private void assertMigrationGrantsInPlace(String migration, String clientId, List<String> granted)
            throws Exception {
        List<String> existing = jdbc.queryForList(
                "SELECT id FROM service_clients WHERE client_id = ? AND deleted_at IS NULL",
                String.class, clientId);
        String clientRowId = existing.isEmpty() ? UUID.randomUUID().toString() : existing.get(0);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO service_clients (id, client_id, secret_hash, created_at, updated_at) "
                            + "VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                    clientRowId, clientId, "$2a$12$fixturehashfixturehashfixturehashfixturehashfixtureha");
        }
        List<String> previousGrants = jdbc.queryForList(
                "SELECT scope FROM service_client_scopes WHERE service_client_id = ?", String.class, clientRowId);
        try {
            jdbc.update("INSERT IGNORE INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                    clientRowId, UNRELATED_SCOPE);
            for (String scope : granted) {
                jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ? AND scope = ?",
                        clientRowId, scope);
            }
            String secretHashBefore = secretHashOf(clientRowId);

            runMigration(migration);
            runMigration(migration);

            for (String scope : granted) {
                assertThat(countGrant(clientRowId, scope)).as(scope).isEqualTo(1);
            }
            assertThat(countGrant(clientRowId, UNRELATED_SCOPE)).isEqualTo(1);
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

    private int countGrant(String clientRowId, String scope) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM service_client_scopes "
                + "WHERE service_client_id = ? AND scope = ?", Integer.class, clientRowId, scope);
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

    private void runMigration(String migration) throws Exception {
        String script;
        try (InputStream in = getClass().getResourceAsStream(migration)) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
