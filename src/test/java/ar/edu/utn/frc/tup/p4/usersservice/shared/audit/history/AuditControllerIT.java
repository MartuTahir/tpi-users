package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GET /api/users/admin/audit: only an ADMIN reads the log, and the filters
 * narrow it. RANDOM_PORT and a real socket because {@code @PreAuthorize} needs
 * the whole filter chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditControllerIT extends AbstractIntegrationTest {

    private static final String AUDIT_PATH = "/api/users/admin/audit";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper json;

    private UUID admin;
    private UUID professor;
    private UUID target;

    @BeforeEach
    void seed() {
        admin = persistActive(Role.ADMIN);
        professor = persistActive(Role.PROFESSOR);
        target = persistActive(Role.STUDENT);
        // Two updates of the same user leave two snapshots in users_audit.
        changeRole(target, Role.PROFESSOR);
        changeRole(target, Role.STUDENT);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void an_admin_lists_the_history_of_a_user() throws Exception {
        HttpResponse<String> response = get("?entityId=" + target, admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("total").asLong()).isEqualTo(2);
        assertThat(body.get("items")).hasSize(2);
        JsonNode newest = body.get("items").get(0);
        JsonNode oldest = body.get("items").get(1);
        assertThat(newest.get("entityType").asText()).isEqualTo("USER");
        assertThat(newest.get("entityId").asText()).isEqualTo(target.toString());
        // The snapshot is the state BEFORE each update: STUDENT before the first
        // change, PROFESSOR before the second. The newest entry is the latter.
        assertThat(newest.get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
        assertThat(oldest.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
        assertThat(Instant.parse(newest.get("changedAt").asText()))
                .isAfterOrEqualTo(Instant.parse(oldest.get("changedAt").asText()));
    }

    @Test
    void a_non_admin_gets_403() throws Exception {
        HttpResponse<String> response = get("", professor, "PROFESSOR");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
    }

    @Test
    void the_entity_filter_excludes_other_kinds_of_entity() throws Exception {
        JsonNode body = json.readTree(
                get("?entityId=" + target + "&entity=SERVICE_CLIENT", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isZero();
        assertThat(body.get("items")).isEmpty();
    }

    @Test
    void the_date_range_filter_applies() throws Exception {
        Instant future = Instant.now().plusSeconds(3600);

        JsonNode body = json.readTree(
                get("?entityId=" + target + "&from=" + future, admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isZero();
    }

    @Test
    void the_to_filter_is_an_exclusive_upper_bound() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        Instant future = Instant.now().plusSeconds(3600);

        JsonNode beforeAnyEntry = json.readTree(
                get("?entityId=" + target + "&to=" + past, admin, "ADMIN").body());
        assertThat(beforeAnyEntry.get("total").asLong()).isZero();

        String window = "?entityId=" + target + "&from=" + past + "&to=" + future;
        JsonNode wholeLog = json.readTree(get(window, admin, "ADMIN").body());
        assertThat(wholeLog.get("total").asLong()).isEqualTo(2);

        Instant newest = Instant.parse(wholeLog.get("items").get(0).get("changedAt").asText());
        JsonNode upToNewest = json.readTree(
                get("?entityId=" + target + "&to=" + newest, admin, "ADMIN").body());
        assertThat(upToNewest.get("total").asLong()).isLessThan(2);
        for (JsonNode item : upToNewest.get("items")) {
            assertThat(Instant.parse(item.get("changedAt").asText())).isBefore(newest);
        }
    }

    @Test
    void a_to_not_after_from_is_a_validation_error() throws Exception {
        for (String query : new String[] {
                "?from=2030-01-01T00:00:00Z&to=2029-01-01T00:00:00Z",
                "?from=2030-01-01T00:00:00Z&to=2030-01-01T00:00:00Z"}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.body()).contains("validation");
        }
    }

    @Test
    void the_actor_filter_keeps_only_entries_that_user_produced() throws Exception {
        UUID producer = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", producer, null));
        // The insert ran unauthenticated, so the first snapshot carries no actor;
        // every snapshot after the first change was written by the producer.
        changeRole(producer, Role.PROFESSOR);
        changeRole(producer, Role.STUDENT);
        changeRole(producer, Role.PROFESSOR);

        JsonNode all = json.readTree(get("?entityId=" + producer, admin, "ADMIN").body());
        assertThat(all.get("total").asLong()).isEqualTo(3);

        JsonNode produced = json.readTree(
                get("?entityId=" + producer + "&actor=" + producer, admin, "ADMIN").body());
        assertThat(produced.get("total").asLong()).isEqualTo(2);
        for (JsonNode item : produced.get("items")) {
            assertThat(item.get("actorUser").asText()).isEqualTo(producer.toString());
        }

        JsonNode notProduced = json.readTree(
                get("?entityId=" + producer + "&actor=" + professor, admin, "ADMIN").body());
        assertThat(notProduced.get("total").asLong()).isZero();
    }

    @Test
    void the_entity_id_filter_never_returns_another_users_entries() throws Exception {
        UUID other = persistActive(Role.STUDENT);
        changeRole(other, Role.PROFESSOR);
        changeRole(other, Role.STUDENT);

        JsonNode body = json.readTree(get("?entityId=" + target, admin, "ADMIN").body());
        assertThat(body.get("total").asLong()).isEqualTo(2);
        for (JsonNode item : body.get("items")) {
            assertThat(item.get("entityId").asText()).isEqualTo(target.toString());
        }

        JsonNode otherBody = json.readTree(get("?entityId=" + other, admin, "ADMIN").body());
        assertThat(otherBody.get("total").asLong()).isEqualTo(2);
    }

    @Test
    void paging_cuts_the_page_out_of_the_merged_log() throws Exception {
        JsonNode body = json.readTree(
                get("?entityId=" + target + "&size=1&page=1", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isEqualTo(2);
        assertThat(body.get("items")).hasSize(1);
        assertThat(body.get("items").get(0).get("snapshot").get("role").asText()).isEqualTo("STUDENT");
    }

    @Test
    void a_bad_page_size_is_a_validation_error() throws Exception {
        HttpResponse<String> response = get("?size=0", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("validation");
    }

    @Test
    void a_page_beyond_the_read_window_is_a_validation_error() throws Exception {
        for (String query : new String[] {"?page=2147483647&size=100", "?page=100&size=100"}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.body()).contains("validation");
        }
    }

    @Test
    void the_last_page_inside_the_read_window_is_served() throws Exception {
        HttpResponse<String> response = get("?page=99&size=100", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(200);
    }

    private void authenticate(GatewayPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private void changeRole(UUID id, Role role) {
        transactions.executeWithoutResult(status -> {
            User managed = users.findById(id).orElseThrow();
            managed.changeRole(role);
            users.saveAndFlush(managed);
        });
    }

    private UUID persistActive(Role role) {
        User u = User.create("Audit", "Reader", "audit-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return users.saveAndFlush(u).getId();
    }

    private HttpResponse<String> get(String query, UUID caller, String roles)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, caller.toString())
                        .header(IdentityHeaders.USER_ROLES, roles)
                        .uri(URI.create("http://localhost:" + port + AUDIT_PATH + query))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
