package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformSettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * /admin/settings/git-link: only an ADMIN reads or changes the requirement, and
 * the change shows up in the audit log with the admin as its author. RANDOM_PORT
 * and a real socket because {@code @PreAuthorize} needs the whole filter chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformSettingsControllerIT extends AbstractIntegrationTest {

    private static final String PATH = "/api/users/admin/settings/git-link";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired PlatformSettingsService settings;
    @Autowired ObjectMapper json;

    private UUID admin;
    private UUID student;

    @BeforeEach
    void seed() {
        admin = persistActive(Role.ADMIN);
        student = persistActive(Role.STUDENT);
    }

    @AfterEach
    void restoreDefault() {
        settings.changeGitLinkRequired(true);
    }

    @Test
    void an_admin_reads_the_requirement() throws Exception {
        HttpResponse<String> response = send("GET", null, admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("git_link_required").asBoolean()).isTrue();
    }

    @Test
    void an_admin_changes_the_requirement_without_a_redeploy() throws Exception {
        HttpResponse<String> put = send("PUT", "{\"git_link_required\": false}", admin, "ADMIN");

        assertThat(put.statusCode()).isEqualTo(200);
        assertThat(json.readTree(put.body()).get("git_link_required").asBoolean()).isFalse();
        assertThat(json.readTree(send("GET", null, admin, "ADMIN").body())
                .get("git_link_required").asBoolean()).isFalse();
    }

    @Test
    void the_current_value_says_who_set_it_and_when() throws Exception {
        JsonNode put = json.readTree(send("PUT", "{\"git_link_required\": false}", admin, "ADMIN").body());
        JsonNode get = json.readTree(send("GET", null, admin, "ADMIN").body());

        for (JsonNode body : new JsonNode[] {put, get}) {
            assertThat(body.get("updated_by").asText()).isEqualTo(admin.toString());
            assertThat(Instant.parse(body.get("updated_at").asText())).isNotNull();
        }
        // The PUT answers with the in-memory instant, the GET with the one MySQL
        // stored at microsecond precision: same write, so they agree to the millisecond.
        assertThat(Instant.parse(put.get("updated_at").asText()).truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(Instant.parse(get.get("updated_at").asText()).truncatedTo(ChronoUnit.MILLIS));
    }

    @Test
    void the_change_is_in_the_audit_log_with_the_admin_as_author() throws Exception {
        // Each entry is a state stamped with whoever wrote it: the newest is the setting as it
        // is now, and the one behind it is the state the first change left.
        send("PUT", "{\"git_link_required\": false}", admin, "ADMIN");
        send("PUT", "{\"git_link_required\": true}", admin, "ADMIN");

        HttpResponse<String> audit = send("GET", null, "/api/users/admin/audit?entity=PLATFORM_SETTINGS", admin, "ADMIN");

        JsonNode items = json.readTree(audit.body()).get("items");
        JsonNode current = items.get(0);
        JsonNode previous = items.get(1);
        assertThat(current.get("entity_type").asText()).isEqualTo("PLATFORM_SETTINGS");
        assertThat(current.get("current").asBoolean()).isTrue();
        assertThat(current.get("snapshot").get("git_link_required").asBoolean()).isTrue();
        assertThat(current.get("actor_user").asText()).isEqualTo(admin.toString());
        assertThat(current.get("changed_fields")).extracting(JsonNode::asText).containsExactly("git_link_required");
        assertThat(previous.get("current").asBoolean()).isFalse();
        assertThat(previous.get("snapshot").get("git_link_required").asBoolean()).isFalse();
        assertThat(previous.get("actor_user").asText()).isEqualTo(admin.toString());
    }

    @Test
    void a_student_cannot_read_or_change_the_requirement() throws Exception {
        HttpResponse<String> put = send("PUT", "{\"git_link_required\": false}", student, "STUDENT");
        HttpResponse<String> get = send("GET", null, student, "STUDENT");

        assertThat(put.statusCode()).isEqualTo(403);
        assertThat(get.statusCode()).isEqualTo(403);
        assertThat(json.readTree(put.body()).get("type").asText()).endsWith("access-denied");
        assertThat(settings.gitLinkRequired()).isTrue();
    }

    @Test
    void a_body_without_the_flag_is_a_validation_error() throws Exception {
        HttpResponse<String> response = send("PUT", "{}", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readTree(response.body()).get("type").asText()).endsWith("validation");
        assertThat(settings.gitLinkRequired()).isTrue();
    }

    private UUID persistActive(Role role) {
        User u = User.create("Settings", "Admin", "settings-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return users.saveAndFlush(u).getId();
    }

    private HttpResponse<String> send(String method, String body, UUID caller, String roles)
            throws IOException, InterruptedException {
        return send(method, body, PATH, caller, roles);
    }

    private HttpResponse<String> send(String method, String body, String path, UUID caller, String roles)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, roles)
                .header("Content-Type", "application/json")
                .uri(URI.create("http://localhost:" + port + path))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
