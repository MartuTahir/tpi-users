package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;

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
 * The mascot endpoints of the organization admin, through the real HTTP stack: request binding and
 * validation, and the permission wiring that a direct call of the controller skips.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationMascotSettingsApiIT extends AbstractIntegrationTest {
    private static final String PATH = "/api/users/me/organization/settings/mascot";

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired ObjectMapper json;

    @Test
    void a_request_without_an_identity_is_not_authenticated() throws Exception {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + PATH)).GET().build();

        assertProblem(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()), 401,
                "not-authenticated");
    }

    @Test
    void a_service_caller_is_refused() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + PATH))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, organization.getId().toString())
                .GET().build();

        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void an_admin_of_the_organization_without_the_permission_is_refused_to_read_and_to_change() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = account(organization.getId(), Role.ADMIN).getId();

        assertProblem(call(actor, organization.getId(), "GET", PATH, null), 403, "access-denied");
        assertProblem(call(actor, organization.getId(), "PUT", PATH, body("ROBOT", true, true, true)), 403,
                "access-denied");
        assertThat(organizations.findById(organization.getId()).orElseThrow().getMascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void an_admin_with_the_permission_reads_and_changes_the_setting_of_their_organization() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = adminWithPermissions(organization.getId());

        HttpResponse<String> before = call(actor, organization.getId(), "GET", PATH, null);
        assertThat(before.statusCode()).isEqualTo(200);
        assertThat(json.readTree(before.body()).path("mascot").asText()).isEqualTo("NONE");

        HttpResponse<String> changed = call(actor, organization.getId(), "PUT", PATH,
                body("ROBOT", true, false, true));

        assertThat(changed.statusCode()).isEqualTo(200);
        JsonNode answer = json.readTree(changed.body());
        assertThat(answer.path("organization_id").asText()).isEqualTo(organization.getId().toString());
        assertThat(answer.path("mascot").asText()).isEqualTo("ROBOT");
        assertThat(answer.path("on_sign_in").asBoolean()).isTrue();
        assertThat(answer.path("for_students").asBoolean()).isFalse();
        assertThat(answer.path("for_staff").asBoolean()).isTrue();
        Organization stored = organizations.findById(organization.getId()).orElseThrow();
        assertThat(stored.getMascot()).isEqualTo(Mascot.ROBOT);
        assertThat(stored.isMascotOnSignIn()).isTrue();
        assertThat(stored.isMascotForStudents()).isFalse();
        assertThat(stored.isMascotForStaff()).isTrue();
    }

    @Test
    void a_drawing_of_the_ui_kit_is_stored_by_its_name() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = adminWithPermissions(organization.getId());

        HttpResponse<String> response = call(actor, organization.getId(), "PUT", PATH,
                body("DATABASE", true, true, true));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("mascot").asText()).isEqualTo("DATABASE");
        assertThat(organizations.findById(organization.getId()).orElseThrow().getMascot())
                .isEqualTo(Mascot.DATABASE);
    }

    @Test
    void choosing_no_mascot_stores_every_place_as_off_even_if_the_request_says_otherwise() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = adminWithPermissions(organization.getId());
        call(actor, organization.getId(), "PUT", PATH, body("ROBOT", true, true, true));

        HttpResponse<String> response = call(actor, organization.getId(), "PUT", PATH,
                body("NONE", true, true, true));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode answer = json.readTree(response.body());
        assertThat(answer.path("mascot").asText()).isEqualTo("NONE");
        assertThat(answer.path("on_sign_in").asBoolean()).isFalse();
        assertThat(answer.path("for_students").asBoolean()).isFalse();
        assertThat(answer.path("for_staff").asBoolean()).isFalse();
    }

    @Test
    void a_missing_field_is_a_bad_request() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = adminWithPermissions(organization.getId());

        HttpResponse<String> response = call(actor, organization.getId(), "PUT", PATH,
                "{\"mascot\":\"ROBOT\",\"on_sign_in\":true,\"for_students\":true}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(organizations.findById(organization.getId()).orElseThrow().getMascot()).isEqualTo(Mascot.NONE);
    }

    @Test
    void an_unknown_mascot_is_a_bad_request() throws Exception {
        Organization organization = organizations.saveAndFlush(Organization.create(slug(), "Mascot organization"));
        UUID actor = adminWithPermissions(organization.getId());

        HttpResponse<String> response = call(actor, organization.getId(), "PUT", PATH,
                body("DRAGON", true, true, true));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(organizations.findById(organization.getId()).orElseThrow().getMascot()).isEqualTo(Mascot.NONE);
    }

    private UUID adminWithPermissions(UUID organizationId) {
        UUID id = account(organizationId, Role.ADMIN).getId();
        for (String permission : List.of(UsersPermissions.ORGANIZATION_READ, UsersPermissions.ORGANIZATION_WRITE)) {
            grants.saveAndFlush(UserPermissionGrant.of(id, permission, UserPermissionGrant.Effect.ALLOW, null,
                    Instant.now()));
        }
        return id;
    }

    private User account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                "mascot-" + UUID.randomUUID() + "@example.edu", "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private HttpResponse<String> call(UUID caller, UUID organizationId, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher)
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN")
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response, int status, String typeSuffix) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).path("type").asText()).endsWith(typeSuffix);
    }

    private static String body(String mascot, boolean onSignIn, boolean forStudents, boolean forStaff) {
        return "{\"mascot\":\"" + mascot + "\",\"on_sign_in\":" + onSignIn + ",\"for_students\":" + forStudents
                + ",\"for_staff\":" + forStaff + "}";
    }

    private static String slug() {
        return "mascot-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
