package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Service-to-service organization lookup by id: guard, tenant isolation, payload and the client scope grant. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationServiceLookupIT extends AbstractIntegrationTest {

    private static final String SCOPE = "users.organizations.read";
    private static final String ACCESS_DENIED = "https://tpi.utn.frc/errors/access-denied";
    private static final String NOT_AUTHENTICATED = "https://tpi.utn.frc/errors/not-authenticated";
    private static final String ROUTE_NOT_FOUND = "https://tpi.utn.frc/errors/route-not-found";

    @LocalServerPort
    int port;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ScopeCatalog scopeCatalog;

    private Organization seedOrganization(String label) {
        String slug = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        return organizationRepository.saveAndFlush(Organization.create(slug, "Name " + label));
    }

    @Test
    void returns_the_five_fields_when_the_scope_is_present() throws Exception {
        Organization organization = seedOrganization("lookup");

        JsonNode body = json(get(organization.getId(), "MS," + SCOPE, organization.getId()), 200);

        assertThat(body.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "slug", "name", "display_name", "status");
        assertThat(body.get("id").asText()).isEqualTo(organization.getId().toString());
        assertThat(body.get("slug").asText()).isEqualTo(organization.getSlug());
        assertThat(body.get("name").asText()).isEqualTo("Name lookup");
        assertThat(body.get("display_name").asText()).isEqualTo(organization.getDisplayName());
        assertThat(body.get("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void answers_401_without_identity_and_403_without_the_scope() throws Exception {
        Organization organization = seedOrganization("guard");

        assertProblem(get(organization.getId(), null, organization.getId()), 401, NOT_AUTHENTICATED);
        assertProblem(get(organization.getId(), "MS,users.identity.lookup", organization.getId()),
                403, ACCESS_DENIED);
    }

    @Test
    void answers_404_for_another_organization_id() throws Exception {
        Organization own = seedOrganization("own");
        Organization other = seedOrganization("other");

        assertProblem(get(other.getId(), "MS," + SCOPE, own.getId()), 404, ROUTE_NOT_FOUND);
    }

    @Test
    void answers_404_for_an_unknown_id() throws Exception {
        UUID unknown = UUID.randomUUID();

        assertProblem(get(unknown, "MS," + SCOPE, unknown), 404, ROUTE_NOT_FOUND);
    }

    @Test
    void returns_a_suspended_organization_with_its_status() throws Exception {
        Organization organization = seedOrganization("suspended");
        organization.suspend();
        organizationRepository.saveAndFlush(organization);

        JsonNode body = json(get(organization.getId(), "MS," + SCOPE, organization.getId()), 200);

        assertThat(body.get("status").asText()).isEqualTo("SUSPENDED");
    }

    @Test
    void the_scope_is_in_the_closed_catalogue_for_the_users_service() {
        assertThat(scopeCatalog.isIssuable(SCOPE)).isTrue();
        assertThat(scopeCatalog.audienceFor(SCOPE)).isEqualTo("users-service");
    }

    @Test
    void the_migration_grants_the_scope_to_the_backoffice_client_once() throws Exception {
        List<String> existing = jdbc.queryForList(
                "SELECT id FROM service_clients WHERE client_id = 'backoffice-service' AND deleted_at IS NULL",
                String.class);
        String clientRowId = existing.isEmpty() ? UUID.randomUUID().toString() : existing.get(0);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO service_clients (id, client_id, secret_hash, created_at, updated_at) "
                            + "VALUES (?, 'backoffice-service', ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                    clientRowId, "$2a$12$fixturehashfixturehashfixturehashfixturehashfixtureha");
        }
        try {
            jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ? AND scope = ?",
                    clientRowId, SCOPE);

            runMigration();
            runMigration();

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_client_scopes "
                    + "WHERE service_client_id = ? AND scope = ?", Integer.class, clientRowId, SCOPE)).isEqualTo(1);
        } finally {
            if (existing.isEmpty()) {
                jdbc.update("DELETE FROM service_client_scopes WHERE service_client_id = ?", clientRowId);
                jdbc.update("DELETE FROM service_client_token_types WHERE service_client_id = ?", clientRowId);
                jdbc.update("DELETE FROM service_clients WHERE id = ?", clientRowId);
            }
        }
    }

    private void runMigration() throws Exception {
        String script;
        try (InputStream in = getClass().getResourceAsStream(
                "/db/migration/V219__backoffice_organization_read_scope.sql")) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private HttpResponse<String> get(UUID organizationId, String scopes, UUID contextOrganizationId)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/users/organizations/" + organizationId)).GET();
        if (scopes != null) {
            builder.header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                    .header(IdentityHeaders.SERVICE_ID, "backoffice-service")
                    .header(IdentityHeaders.SERVICE_SCOPES, scopes);
        }
        if (contextOrganizationId != null) {
            builder.header(IdentityHeaders.ORGANIZATION_ID, contextOrganizationId.toString());
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> response, int expectedStatus) throws IOException {
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        return objectMapper.readTree(response.body());
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        assertThat(objectMapper.readTree(response.body()).get("type").asText()).isEqualTo(type);
    }
}
