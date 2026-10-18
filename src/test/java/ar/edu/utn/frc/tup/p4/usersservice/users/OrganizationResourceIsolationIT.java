package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Organization scoping for identity, roster, whitelist, history and internal lookup routes. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationResourceIsolationIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired LoginHistoryRepository loginHistory;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private UUID organizationA;
    private UUID organizationB;
    private User adminA;
    private User adminB;
    private User sameEmailA;
    private User sameEmailB;
    private String sharedEmail;

    @BeforeEach
    void createTwoOrganizationsWithTheSameEmail() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Organization first = organizations.saveAndFlush(Organization.create("org-a-" + suffix, "Org A"));
        Organization second = organizations.saveAndFlush(Organization.create("org-b-" + suffix, "Org B"));
        organizationA = first.getId();
        organizationB = second.getId();
        sharedEmail = "same-user-" + suffix + "@utn.edu.ar";
        adminA = account(organizationA, Role.ADMIN, "admin-a-" + suffix + "@utn.edu.ar");
        adminB = account(organizationB, Role.ADMIN, "admin-b-" + suffix + "@utn.edu.ar");
        sameEmailA = account(organizationA, Role.STUDENT, sharedEmail);
        sameEmailB = account(organizationB, Role.STUDENT, sharedEmail);
    }

    @Test
    void person_crud_directory_and_access_history_stay_inside_the_callers_organization() throws Exception {
        loginHistory.saveAndFlush(LoginHistory.create(sameEmailA.getId(), Instant.now(), "203.0.113.10",
                "Firefox", "AR", "Cordoba"));
        loginHistory.saveAndFlush(LoginHistory.create(sameEmailB.getId(), Instant.now(), "203.0.113.11",
                "Chrome", "AR", "Rosario"));

        HttpResponse<String> directory = personGet("/api/users", adminA, organizationA);
        assertThat(directory.statusCode()).isEqualTo(200);
        JsonNode directoryBody = json.readTree(directory.body());
        assertThat(directoryBody.toString()).contains(sameEmailA.getId().toString())
                .doesNotContain(sameEmailB.getId().toString());

        assertThat(personGet("/api/users/profile/" + sameEmailA.getId(), adminA, organizationA).statusCode())
                .isEqualTo(200);
        assertRouteNotFound(personGet("/api/users/profile/" + sameEmailB.getId(), adminA, organizationA));
        assertRouteNotFound(personGet("/api/users/profile/" + sameEmailB.getId() + "/mini", adminA, organizationA));

        HttpResponse<String> crossRoleChange = personPatch("/api/users/" + sameEmailB.getId() + "/role",
                "{\"role\":\"PROFESSOR\"}", adminA, organizationA);
        assertRouteNotFound(crossRoleChange);
        assertThat(users.findById(sameEmailB.getId()).orElseThrow().getRole()).isEqualTo(Role.STUDENT);

        HttpResponse<String> crossDeactivation = personDelete("/api/users/" + sameEmailB.getId(),
                "{\"password\":\"validpassword1\",\"two_factor_code\":\"123456\","
                        + "\"username_confirmation\":\"" + sharedEmail + "\"}", adminA, organizationA);
        assertRouteNotFound(crossDeactivation);
        assertThat(users.findById(sameEmailB.getId()).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.ACTIVE);

        HttpResponse<String> ownHistory = personGet(
                "/api/users/" + sameEmailA.getId() + "/access-history", adminA, organizationA);
        assertThat(ownHistory.statusCode()).isEqualTo(200);
        assertThat(json.readTree(ownHistory.body()).get("total_elements").asLong()).isEqualTo(1);
        assertRouteNotFound(personGet("/api/users/" + sameEmailB.getId() + "/access-history", adminA, organizationA));
    }

    @Test
    void batch_email_whitelist_and_internal_id_lookups_use_the_gateway_organization() throws Exception {
        EmailWhitelist entryA = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                organizationA, sharedEmail, Role.PROFESSOR, adminA.getId()));
        EmailWhitelist entryB = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                organizationB, sharedEmail, Role.PROFESSOR, adminB.getId()));

        HttpResponse<String> rosterA = servicePost("/api/users/by-emails/contextual", organizationA,
                "users.roster.read", "{\"emails\":[\"" + sharedEmail + "\"]}");
        HttpResponse<String> rosterB = servicePost("/api/users/by-emails/contextual", organizationB,
                "users.roster.read", "{\"emails\":[\"" + sharedEmail + "\"]}");
        assertThat(rosterA.statusCode()).isEqualTo(200);
        assertThat(rosterB.statusCode()).isEqualTo(200);
        assertThat(json.readTree(rosterA.body()).get(0).get("user_id").asText())
                .isEqualTo(sameEmailA.getId().toString());
        assertThat(json.readTree(rosterB.body()).get(0).get("user_id").asText())
                .isEqualTo(sameEmailB.getId().toString());

        HttpResponse<String> whitelistA = personGet("/api/users/whitelist", adminA, organizationA);
        assertThat(whitelistA.statusCode()).isEqualTo(200);
        JsonNode whitelistBody = json.readTree(whitelistA.body());
        assertThat(whitelistBody.get("content").toString()).contains(entryA.getId().toString())
                .doesNotContain(entryB.getId().toString());
        assertRouteNotFound(personDelete("/api/users/whitelist/" + entryB.getId(), "", adminA, organizationA));

        HttpResponse<String> ownPermissions = serviceGet(
                "/api/users/internal/authz/users/" + sameEmailA.getId() + "/permissions",
                organizationA, "MS,users.authz.read");
        assertThat(ownPermissions.statusCode()).isEqualTo(200);
        HttpResponse<String> otherPermissions = serviceGet(
                "/api/users/internal/authz/users/" + sameEmailB.getId() + "/permissions",
                organizationA, "MS,users.authz.read");
        assertThat(otherPermissions.statusCode()).isEqualTo(200);
        assertThat(json.readTree(otherPermissions.body()).get("organization_id").asText())
                .isEqualTo(organizationB.toString());

        HttpResponse<String> ownPreferences = serviceGet(
                "/api/users/internal/notification-preferences/" + sameEmailA.getId(), organizationA,
                "MS,users.notification-preferences.read");
        assertThat(ownPreferences.statusCode()).isEqualTo(200);
        assertRouteNotFound(serviceGet("/api/users/internal/notification-preferences/" + sameEmailB.getId(),
                organizationA, "MS,users.notification-preferences.read"));

        String deviceRequest = "{\"student_id\":\"" + sameEmailB.getId()
                + "\",\"device_id\":null,\"session_id\":\"" + UUID.randomUUID()
                + "\",\"other_student_ids_in_class\":[],\"cohort_student_ids\":[]}";
        assertRouteNotFound(servicePost("/api/users/attendance/device-signals", organizationA,
                "users.attendance-device.read", deviceRequest));
    }

    @Test
    void audit_history_filters_are_scoped_before_returning_items_or_totals() throws Exception {
        changeRole(sameEmailA, Role.PROFESSOR);
        changeRole(sameEmailB, Role.PROFESSOR);

        JsonNode own = json.readTree(personGet("/api/users/admin/audit?entity=USER&entity_id="
                + sameEmailA.getId(), adminA, organizationA).body());
        assertThat(own.get("total").asLong()).isGreaterThan(0);
        assertThat(own.get("items").toString()).contains(sameEmailA.getId().toString())
                .doesNotContain(sameEmailB.getId().toString());

        JsonNode cross = json.readTree(personGet("/api/users/admin/audit?entity=USER&entity_id="
                + sameEmailB.getId(), adminA, organizationA).body());
        assertThat(cross.get("total").asLong()).isZero();
        assertThat(cross.get("items")).isEmpty();
    }

    private User account(UUID organizationId, Role role, String email) {
        User user = User.createForOrganization(organizationId, "Same", "User", email, "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        User saved = users.saveAndFlush(user);
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), role);
        return saved;
    }

    private void changeRole(User user, Role role) {
        transactions.executeWithoutResult(status -> {
            User managed = users.findById(user.getId()).orElseThrow();
            managed.changeRole(role);
            users.saveAndFlush(managed);
        });
    }

    private HttpResponse<String> personGet(String path, User actor, UUID organizationId)
            throws IOException, InterruptedException {
        return request("GET", path, actor, organizationId, null);
    }

    private HttpResponse<String> personPatch(String path, String body, User actor, UUID organizationId)
            throws IOException, InterruptedException {
        return request("PATCH", path, actor, organizationId, body);
    }

    private HttpResponse<String> personDelete(String path, String body, User actor, UUID organizationId)
            throws IOException, InterruptedException {
        return request("DELETE", path, actor, organizationId, body);
    }

    private HttpResponse<String> request(String method, String path, User actor, UUID organizationId, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, actor.getId().toString())
                .header(IdentityHeaders.USER_ROLES, actor.getRole().name())
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> serviceGet(String path, UUID organizationId, String scopes)
            throws IOException, InterruptedException {
        return serviceRequest("GET", path, organizationId, scopes, null);
    }

    private HttpResponse<String> servicePost(String path, UUID organizationId, String scopes, String body)
            throws IOException, InterruptedException {
        return serviceRequest("POST", path, organizationId, scopes, body);
    }

    private HttpResponse<String> serviceRequest(String method, String path, UUID organizationId,
                                               String scopes, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "isolation-test")
                .header(IdentityHeaders.SERVICE_SCOPES, scopes)
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertRouteNotFound(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json.readTree(response.body()).get("type").asText()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND.toString());
    }
}
