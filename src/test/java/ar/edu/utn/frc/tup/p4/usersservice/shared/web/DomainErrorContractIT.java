package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #159: the domain rules answer their own {@code code}, {@code params} and
 * {@code errors[]} over HTTP, while {@code type} and {@code detail} stay as they
 * always were.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeBackoffice.Config.class)
class DomainErrorContractIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String JSON_TYPE = "application/json";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String REGISTER_STUDENT = "/api/users/public/registration/student";
    private static final String VALIDATION_TYPE = "https://tpi.utn.frc/errors/validation";
    private static final String PROFILE_DETAILS = "/api/users/me/profile-details";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService termsVersions;
    @Autowired JdbcTemplate jdbc;
    @Autowired FactoryPackSeeder packs;
    @Autowired InitialPackAssignment initialPacks;

    /** Users this test created; only these are retired afterwards, never another class's rows. */
    private final List<UUID> created = new ArrayList<>();

    @AfterEach
    void retireFixtures() {
        // Logical deletion, as everywhere else: rows that reference the user (sessions, history) stay valid.
        for (UUID id : created) {
            jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP, account_status = 'DEACTIVATED' WHERE id = ?",
                    id.toString());
        }
        created.clear();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private User activeUser(Role role) {
        User user = User.createForOrganization(TUP_ID, "First", "Last", "domain-" + UUID.randomUUID() + "@frc.utn.edu.ar",
                "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        packs.seed();
        initialPacks.forRole(saved.getId(), role);
        created.add(saved.getId());
        return saved;
    }

    private JsonNode singleItem(JsonNode body, String field, String code) {
        assertThat(body.get("errors")).hasSize(1);
        JsonNode item = body.get("errors").get(0);
        assertThat(item.get("field").asText()).isEqualTo(field);
        assertThat(item.get("code").asText()).isEqualTo(code);
        return item.get("params");
    }

    private HttpRequest.Builder asUser(String path, User user) {
        return request(path)
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, user.getId().toString())
                .header(IdentityHeaders.USER_ROLES, user.getRole().name())
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString());
    }

    private JsonNode assertBadRequest(HttpResponse<String> response, String code, String detail) throws IOException {
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(VALIDATION_TYPE);
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(body.get("detail").asText()).isEqualTo(detail);
        return body;
    }

    // The suite shares one database: another class may have published a newer terms version.
    private String liveTermsVersion() {
        return termsVersions.getActiveVersion()
                .map(ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion::getVersionCode).orElseThrow();
    }

    private String registration(String password, String termsVersion) {
        return "{\"first_names\":\"Ana\",\"last_names\":\"Gomez\",\"legajo\":\"L-" + UUID.randomUUID().toString().substring(0, 8)
                + "\",\"email\":\"reg-" + UUID.randomUUID() + "@frc.utn.edu.ar\",\"password\":\"" + password
                + "\",\"invitation_code\":\"X\",\"terms_version\":\"" + termsVersion
                + "\",\"organization_slug\":\"tup\"}";
    }

    @Test
    void an_admin_deactivating_itself_is_users_cannot_deactivate_self_with_its_role() throws Exception {
        User admin = activeUser(Role.ADMIN);

        HttpResponse<String> response = send(asUser("/api/users/" + admin.getId(), admin)
                .header(CONTENT_TYPE, JSON_TYPE)
                .method("DELETE", HttpRequest.BodyPublishers.ofString("{\"password\":\"p\","
                        + "\"two_factor_code\":\"123456\",\"username_confirmation\":\"" + admin.getEmail() + "\"}"))
                .build());

        JsonNode body = assertBadRequest(response, "USERS_CANNOT_DEACTIVATE_SELF",
                "An ADMIN cannot deactivate their own account.");
        assertThat(body.get("params").get("role").asText()).isEqualTo("ADMIN");
        assertThat(body.get("errors")).isEmpty();
    }

    @Test
    void a_gestor_changing_its_own_role_is_users_cannot_change_own_role_with_its_role() throws Exception {
        User manager = activeUser(Role.GESTOR);

        HttpResponse<String> response = send(asUser("/api/users/" + manager.getId() + "/role", manager)
                .header(CONTENT_TYPE, JSON_TYPE)
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"role\":\"PROFESSOR\"}"))
                .build());

        JsonNode body = assertBadRequest(response, "USERS_CANNOT_CHANGE_OWN_ROLE",
                "A GESTOR cannot change their own role.");
        assertThat(body.get("params").get("role").asText()).isEqualTo("GESTOR");
        assertThat(body.get("errors")).isEmpty();
    }

    @Test
    void closing_the_current_session_is_users_cannot_close_current_session() throws Exception {
        User user = activeUser(Role.STUDENT);
        String sessionId = UUID.randomUUID().toString();

        HttpResponse<String> response = send(asUser("/api/users/auth/sessions/" + sessionId, user)
                .header(IdentityHeaders.SESSION_ID, sessionId)
                .DELETE().build());

        JsonNode body = assertBadRequest(response, "USERS_CANNOT_CLOSE_CURRENT_SESSION",
                "The current session cannot be closed remotely.");
        assertThat(body.get("params").isObject()).isTrue();
        assertThat(body.get("errors")).isEmpty();
    }

    @Test
    void an_outdated_terms_version_is_users_terms_version_outdated_with_the_current_one() throws Exception {
        HttpResponse<String> response = send(request(REGISTER_STUDENT)
                .header(CONTENT_TYPE, JSON_TYPE)
                .POST(HttpRequest.BodyPublishers.ofString(registration("a-long-enough-password", "v0"))).build());

        JsonNode body = assertBadRequest(response, "USERS_TERMS_VERSION_OUTDATED",
                "The current Terms and Conditions must be accepted (version " + liveTermsVersion() + ").");
        assertThat(body.get("params").get("currentVersion").asText()).isEqualTo(liveTermsVersion());
        assertThat(body.get("errors")).isEmpty();
    }

    @Test
    void a_multibyte_password_over_72_bytes_but_under_72_characters_is_too_long_in_bytes() throws Exception {
        // 40 characters, 80 UTF-8 bytes.
        String password = "á".repeat(40);

        HttpResponse<String> response = send(request(REGISTER_STUDENT)
                .header(CONTENT_TYPE, JSON_TYPE)
                .POST(HttpRequest.BodyPublishers.ofString(registration(password, liveTermsVersion()))).build());

        JsonNode body = assertBadRequest(response, "VALIDATION_ERROR",
                "The password cannot exceed 72 bytes. Accented characters take more than one byte.");
        assertThat(body.get("errors")).hasSize(1);
        JsonNode item = body.get("errors").get(0);
        assertThat(item.get("field").asText()).isEqualTo("password");
        assertThat(item.get("code").asText()).isEqualTo("VALIDATION_TOO_LONG");
        assertThat(item.get("params").get("max").asInt()).isEqualTo(72);
        assertThat(item.get("params").get("unit").asText()).isEqualTo("bytes");
    }

    @Test
    void a_profile_text_over_its_size_is_too_long_in_characters() throws Exception {
        User user = activeUser(Role.STUDENT);

        HttpResponse<String> response = send(asUser(PROFILE_DETAILS, user)
                .header(CONTENT_TYPE, JSON_TYPE)
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"city\":\"" + "c".repeat(2001) + "\"}"))
                .build());

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(VALIDATION_TYPE);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_ERROR");
        JsonNode params = singleItem(body, "city", "VALIDATION_TOO_LONG");
        assertThat(params.get("max").asInt()).isEqualTo(2000);
        assertThat(params.get("unit").asText()).isEqualTo(ApiException.UNIT_CHARACTERS);
    }

    @Test
    void a_profile_list_over_its_size_is_too_long_in_items() throws Exception {
        User user = activeUser(Role.STUDENT);
        String links = String.join(",", Collections.nCopies(21, "\"https://example.com\""));

        HttpResponse<String> response = send(asUser(PROFILE_DETAILS, user)
                .header(CONTENT_TYPE, JSON_TYPE)
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"social_links\":[" + links + "]}"))
                .build());

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(VALIDATION_TYPE);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_ERROR");
        JsonNode params = singleItem(body, "social_links", "VALIDATION_TOO_LONG");
        assertThat(params.get("max").asInt()).isEqualTo(20);
        assertThat(params.get("unit").asText()).isEqualTo(ApiException.UNIT_ITEMS);
    }
}
