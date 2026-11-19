package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The internal endpoint of the attendance service: who may call it and what the wire looks like. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DeviceSignalsIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String PATH = "/api/users/attendance/device-signals";
    private static final String SCOPE = "users.attendance-device.read";
    private static final String DEVICE = "33333333-3333-3333-3333-333333333333";

    @LocalServerPort int port;
    @Autowired ObjectMapper objectMapper;
    @Autowired ScopeCatalog scopeCatalog;
    @Autowired DeviceHistoryService deviceHistory;
    @Autowired UserRepository users;

    private HttpResponse<String> call(String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> callAsService(String scopes, String body) throws Exception {
        return call(body,
                IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.SERVICE_SCOPES, scopes);
    }

    private String body(UUID student) {
        return "{\"student_id\":\"" + student + "\",\"device_id\":\"" + DEVICE
                + "\",\"session_id\":\"unknown-session\",\"other_student_ids_in_class\":[]}";
    }

    private UUID account() {
        UUID tupId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        User user = User.createForOrganization(tupId, "Device", "Student",
                "device-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    @Test
    void only_a_service_with_the_scope_may_ask() throws Exception {
        UUID student = account();

        assertThat(call(body(student)).statusCode()).isEqualTo(401);
        HttpResponse<String> asUser = call(body(student),
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, UUID.randomUUID().toString(),
                IdentityHeaders.USER_ROLES, "STUDENT");
        // A person never gets in: the account gate of private routes rejects a user that does not exist.
        assertThat(asUser.statusCode()).as(asUser.body()).isEqualTo(401);
        assertThat(callAsService("MS,users.profile.read", body(student)).statusCode()).isEqualTo(403);
        assertThat(callAsService("MS," + SCOPE, body(student)).statusCode()).isEqualTo(200);
        assertThat(scopeCatalog.audienceFor(SCOPE)).isEqualTo("users-service");
    }

    @Test
    void the_answer_uses_snake_case_and_a_logged_in_device_shows_its_other_users() throws Exception {
        UUID student = account();
        UUID other = account();
        deviceHistory.recordLogin(other, DEVICE);

        HttpResponse<String> response = callAsService("MS," + SCOPE, body(student));

        JsonNode json = objectMapper.readTree(response.body());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "known_devices_count", "device_known_for_student", "device_used_by_other_student_ids",
                "device_shared_in_class_with", "device_used_by_cohort_student", "session_started_at");
        assertThat(json.get("device_used_by_other_student_ids").get(0).asText()).isEqualTo(other.toString());
        assertThat(json.get("session_started_at").isNull()).isTrue();
    }

    @Test
    void a_body_without_the_student_is_rejected() throws Exception {
        HttpResponse<String> response = callAsService("MS," + SCOPE,
                "{\"session_id\":\"s\",\"other_student_ids_in_class\":[]}");

        assertThat(response.statusCode()).isEqualTo(400);
    }
}
