package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end checks of {@code POST /api/users/roster/by-ids}. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserRosterByIdsIT extends AbstractIntegrationTest {

    private static final String PATH = "/api/users/roster/by-ids";
    private static final String ROSTER_SCOPES = "MS,users.roster.read";
    private static final String ACCESS_DENIED = "https://tpi.utn.frc/errors/access-denied";
    private static final String VALIDATION = "https://tpi.utn.frc/errors/validation";
    private static final String HASH = "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;

    @Autowired
    UserRepository userRepository;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void security_enforces_401_for_no_identity_403_for_person_or_wrong_scope_and_200_for_roster_scope()
            throws Exception {
        String body = "{\"user_ids\":[\"" + UUID.randomUUID() + "\"]}";
        User caller = saveUser(TUP_ID, "Caller", "Professor", "caller-" + UUID.randomUUID() + "@utn.edu.ar",
                Role.PROFESSOR, AccountStatus.ACTIVE);
        caller.completeOnboarding(true);
        caller.clearFirstLogin();
        userRepository.saveAndFlush(caller);

        assertProblem(send(body), 401, "https://tpi.utn.frc/errors/not-authenticated");
        assertProblem(send(body,
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, caller.getId().toString(),
                IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.USER_ROLES, "PROFESSOR"), 403, ACCESS_DENIED);
        assertProblem(sendAsService("MS,users.profile.read", body), 403, ACCESS_DENIED);
        assertProblem(sendAsService("MS,users.directory.by-ids", body), 403, ACCESS_DENIED);
        assertProblem(sendAsService("MS", body), 403, ACCESS_DENIED);
        assertThat(sendAsService(ROSTER_SCOPES, body).statusCode()).isEqualTo(200);
    }

    @Test
    void a_call_without_organization_context_is_rejected() throws Exception {
        HttpResponse<String> response = send("{\"user_ids\":[\"" + UUID.randomUUID() + "\"]}",
                IdentityHeaders.PRINCIPAL_TYPE, "service",
                IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.SERVICE_SCOPES, ROSTER_SCOPES);

        assertProblem(response, 403, "https://tpi.utn.frc/errors/organization-required");
    }

    @Test
    void returns_name_and_email_per_distinct_id_in_request_order_and_bare_rows_for_missing_ids() throws Exception {
        User professor = saveUser(TUP_ID, "Ana", "Pérez", "ana-" + UUID.randomUUID() + "@utn.edu.ar",
                Role.PROFESSOR, AccountStatus.ACTIVE);
        User suspended = saveUser(TUP_ID, "Luis", "Gómez", "luis-" + UUID.randomUUID() + "@utn.edu.ar",
                Role.ADMIN, AccountStatus.ACTIVE);
        suspended.suspend();
        userRepository.saveAndFlush(suspended);
        User deleted = saveUser(TUP_ID, "Gone", "User", "gone-" + UUID.randomUUID() + "@utn.edu.ar",
                Role.STUDENT, AccountStatus.ACTIVE);
        deleted.deactivate();
        userRepository.saveAndFlush(deleted);
        UUID unknown = UUID.randomUUID();

        HttpResponse<String> response = sendAsService(ROSTER_SCOPES, idsBody(
                professor.getId(), unknown, deleted.getId(), professor.getId(), suspended.getId()));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode rows = objectMapper.readTree(response.body());
        assertThat(rows).hasSize(4);

        JsonNode first = rows.get(0);
        assertThat(first.properties().stream().map(Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder("user_id", "found", "first_names", "last_names", "email", "role",
                        "account_status");
        assertThat(first.get("user_id").asText()).isEqualTo(professor.getId().toString());
        assertThat(first.get("found").asBoolean()).isTrue();
        assertThat(first.get("first_names").asText()).isEqualTo("Ana");
        assertThat(first.get("last_names").asText()).isEqualTo("Pérez");
        assertThat(first.get("email").asText()).isEqualTo(professor.getEmail());
        assertThat(first.get("role").asText()).isEqualTo("PROFESSOR");
        assertThat(first.get("account_status").asText()).isEqualTo("ACTIVE");

        assertBareRow(rows.get(1), unknown);
        assertBareRow(rows.get(2), deleted.getId());

        JsonNode notActive = rows.get(3);
        assertThat(notActive.get("user_id").asText()).isEqualTo(suspended.getId().toString());
        assertThat(notActive.get("found").asBoolean()).isTrue();
        assertThat(notActive.get("email").asText()).isEqualTo(suspended.getEmail());
        assertThat(notActive.get("account_status").asText()).isEqualTo("SUSPENDED");
    }

    @Test
    void ids_of_another_organization_come_back_not_found_without_email() throws Exception {
        Organization organizationB = organizationRepository.saveAndFlush(
                Organization.create("roster-org-b-" + UUID.randomUUID().toString().substring(0, 8), "Organization B"));
        User inTup = saveUser(TUP_ID, "Tup", "User", "tup-" + UUID.randomUUID() + "@utn.edu.ar",
                Role.PROFESSOR, AccountStatus.ACTIVE);
        User inOrganizationB = saveUser(organizationB.getId(), "Other", "User",
                "other-" + UUID.randomUUID() + "@utn.edu.ar", Role.PROFESSOR, AccountStatus.ACTIVE);

        HttpResponse<String> response = sendAsService(ROSTER_SCOPES, idsBody(inTup.getId(), inOrganizationB.getId()));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode rows = objectMapper.readTree(response.body());
        assertThat(rows.get(0).get("found").asBoolean()).isTrue();
        assertThat(rows.get(0).get("email").asText()).isEqualTo(inTup.getEmail());
        assertBareRow(rows.get(1), inOrganizationB.getId());
        assertThat(response.body()).doesNotContain(inOrganizationB.getEmail());
    }

    @Test
    void validation_rejects_missing_empty_oversized_null_and_malformed_ids_and_accepts_500() throws Exception {
        assertProblem(sendAsService(ROSTER_SCOPES, "{}"), 400, VALIDATION);
        assertProblem(sendAsService(ROSTER_SCOPES, "{\"user_ids\":null}"), 400, VALIDATION);
        assertProblem(sendAsService(ROSTER_SCOPES, "{\"user_ids\":[]}"), 400, VALIDATION);
        assertProblem(sendAsService(ROSTER_SCOPES, "{\"user_ids\":[null]}"), 400, VALIDATION);
        assertProblem(sendAsService(ROSTER_SCOPES, "{\"user_ids\":[\"not-a-uuid\"]}"), 400, VALIDATION);
        assertProblem(sendAsService(ROSTER_SCOPES, "{not-valid-json"), 400, VALIDATION);

        assertThat(sendAsService(ROSTER_SCOPES, randomIdsBody(500)).statusCode()).isEqualTo(200);
        assertProblem(sendAsService(ROSTER_SCOPES, randomIdsBody(501)), 400, VALIDATION);
    }

    @Test
    void openApi_documents_the_endpoint_scope_and_limit() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/api/users/public/v3/api-docs")).GET().build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode operation = objectMapper.readTree(response.body()).at("/paths/~1api~1users~1roster~1by-ids/post");
        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.get("security").toString()).contains("serviceToken");
        assertThat(operation.get("description").asText()).contains("users.roster.read", "1..500", "email");
    }

    private User saveUser(UUID organizationId, String firstNames, String lastNames, String email, Role role,
                          AccountStatus status) {
        User user = User.createForOrganization(organizationId, firstNames, lastNames, email, HASH, role, "v1");
        user.forceStatusForTest(status);
        return userRepository.saveAndFlush(user);
    }

    private static void assertBareRow(JsonNode row, UUID id) {
        assertThat(row.properties().stream().map(Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder("user_id", "found");
        assertThat(row.get("user_id").asText()).isEqualTo(id.toString());
        assertThat(row.get("found").asBoolean()).isFalse();
    }

    private static String idsBody(UUID... ids) {
        List<String> quoted = new ArrayList<>();
        for (UUID id : ids) {
            quoted.add("\"" + id + "\"");
        }
        return "{\"user_ids\":[" + String.join(",", quoted) + "]}";
    }

    private static String randomIdsBody(int count) {
        UUID[] ids = new UUID[count];
        for (int i = 0; i < count; i++) {
            ids[i] = UUID.randomUUID();
        }
        return idsBody(ids);
    }

    private JsonNode assertProblem(HttpResponse<String> response, int expectedStatus, String expectedType)
            throws IOException {
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(expectedType);
        return body;
    }

    private HttpResponse<String> sendAsService(String scopes, String jsonBody)
            throws IOException, InterruptedException {
        return send(jsonBody,
                IdentityHeaders.PRINCIPAL_TYPE, "service",
                IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_SCOPES, scopes);
    }

    private HttpResponse<String> send(String jsonBody, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(PATH))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
