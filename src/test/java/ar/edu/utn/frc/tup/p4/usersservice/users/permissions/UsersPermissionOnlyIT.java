package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every permission-guarded endpoint over real HTTP, with the real services, repositories and
 * database: a loose permission opens it unless a narrower domain hierarchy applies, no permission
 * closes it, and capabilities reflect the effective permission set.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Permission-only decisions, never the role header; a 1 ms cache so a grant or a revocation shows at once.
@TestPropertySource(properties = {"authz.mode=on", "authz.cache.ttl=1ms"})
@Import(FakeBackoffice.Config.class)
class UsersPermissionOnlyIT extends AbstractIntegrationTest {

    private static final String ACCESS_DENIED = "access-denied";

    @LocalServerPort private int port;
    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private UserPermissionGrantRepository grants;
    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;

    private UUID organizationId;
    private UUID target;

    @BeforeEach
    void organizationWithATarget() {
        seeder.seed();
        organizationId = organizations.saveAndFlush(Organization.create(
                "m31-" + UUID.randomUUID().toString().substring(0, 8), "M31 permission only")).getId();
        target = account(Role.PROFESSOR);
    }

    private UUID account(Role role) {
        User user = User.createForOrganization(organizationId, "M31", role.name(),
                "m31-" + UUID.randomUUID() + "@utn.edu.ar", "hash", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private void grant(UUID account, String code) {
        grants.saveAndFlush(UserPermissionGrant.of(account, code, UserPermissionGrant.Effect.ALLOW, null,
                Instant.now()));
    }

    private void revoke(UUID account, String code) {
        grants.deleteById(new UserPermissionGrant.Key(account, code));
        grants.flush();
    }

    @Test
    void aLoosePermissionOpensEachEndpointAndRevokingItClosesItAgain() throws Exception {
        UUID caller = account(Role.STUDENT);
        for (var entry : UsersRoleEquivalenceTest.PERMISSION_OF.entrySet()) {
            String endpoint = entry.getKey();
            for (String permission : entry.getValue()) {
                assertLoosePermission(endpoint, permission, caller);
            }
        }
    }

    private void assertLoosePermission(String endpoint, String permission, UUID caller) throws Exception {
        assertThat(denied(endpoint, caller)).as("%s without %s", endpoint, permission).isTrue();
        assertThat(capabilities(caller)).as("capabilities without %s", permission)
                .doesNotContain("\"" + permission + "\"");

        grant(caller, permission);
        if (UsersRoleEquivalenceTest.isPlatformOnly(endpoint)) {
            assertThat(denied(endpoint, caller)).as("a loose organization grant never opens %s", endpoint).isTrue();
            revoke(caller, permission);
            return;
        }
        assertThat(denied(endpoint, caller)).as("%s with %s", endpoint, permission).isFalse();
        assertThat(capabilities(caller)).as("capabilities with %s", permission)
                .contains("\"" + permission + "\"");

        revoke(caller, permission);
        assertThat(denied(endpoint, caller)).as("%s after revoking %s", endpoint, permission).isTrue();
        assertThat(capabilities(caller)).doesNotContain("\"" + permission + "\"");
    }

    @Test
    void listingsAreScopedByThePermissionsAndNotByTheRole() throws Exception {
        UUID professor = target;
        UUID administrator = account(Role.ADMIN);
        UUID student = account(Role.STUDENT);
        UUID caller = account(Role.STUDENT);

        // The route opens with the directory permission; the users permissions then widen what it lists.
        grant(caller, UsersPermissions.DIRECTORY_READ);
        grant(caller, UsersPermissions.USERS_READ);
        Response staffOnly = call("GET", "/api/users", null, caller);
        assertThat(staffOnly.status()).isEqualTo(200);
        assertThat(staffOnly.body()).contains(professor.toString())
                .doesNotContain(administrator.toString()).doesNotContain(student.toString());

        grant(caller, UsersPermissions.USERS_CREATE);
        Response everyone = call("GET", "/api/users", null, caller);
        assertThat(everyone.status()).isEqualTo(200);
        assertThat(everyone.body()).contains(administrator.toString()).contains(student.toString());

        grant(caller, UsersPermissions.WHITELIST_READ);
        grant(caller, UsersPermissions.WHITELIST_REQUESTS_READ);
        assertThat(call("GET", "/api/users/whitelist", null, caller).status()).isEqualTo(200);
        assertThat(call("GET", "/api/users/whitelist/requests", null, caller).status()).isEqualTo(200);
    }

    @Test
    void aDeniedPermissionOfThePackClosesTheEndpointForTheRoleThatHadIt() throws Exception {
        UUID manager = account(Role.GESTOR);
        initial.forRole(manager, Role.GESTOR);
        assertThat(denied("WhitelistController#list", manager)).isFalse();
        assertThat(capabilities(manager)).contains("\"" + UsersPermissions.WHITELIST_READ + "\"");

        grants.saveAndFlush(UserPermissionGrant.of(manager, UsersPermissions.WHITELIST_READ,
                UserPermissionGrant.Effect.DENY, null, Instant.now()));

        assertThat(denied("WhitelistController#list", manager)).isTrue();
        assertThat(capabilities(manager)).doesNotContain("\"" + UsersPermissions.WHITELIST_READ + "\"");
    }

    private boolean denied(String endpoint, UUID caller) throws Exception {
        Response response = switch (endpoint) {
            case "UserController#list" -> call("GET", "/api/users", null, caller);
            case "UserCollectionController#list" -> call("GET", "/api/users/paged", null, caller);
            case "UserController#adminContacts" -> call("GET", "/api/users/admin-contacts", null, caller);
            case "UserController#create" -> call("POST", "/api/users",
                    "{\"first_names\":\"Test\",\"last_names\":\"Admin\",\"email\":\"created@utn.edu.ar\","
                            + "\"password\":\"Str0ng!Pass123\"}", caller);
            case "UserController#deactivate" -> call("DELETE", "/api/users/" + target,
                    "{\"password\":\"current-password\",\"two_factor_code\":\"123456\","
                            + "\"username_confirmation\":\"student@utn.edu.ar\"}", caller);
            case "UserController#changeRole" -> call("PATCH", "/api/users/" + target + "/role",
                    "{\"role\":\"PROFESSOR\"}", caller);
            case "WhitelistController#add" -> call("POST", "/api/users/whitelist",
                    "{\"email\":\"staff@utn.edu.ar\"}", caller);
            case "WhitelistController#remove" -> call("DELETE", "/api/users/whitelist/" + target, null, caller);
            case "WhitelistController#list" -> call("GET", "/api/users/whitelist", null, caller);
            case "WhitelistController#request" -> call("POST", "/api/users/whitelist/requests",
                    "{\"email\":\"request@utn.edu.ar\",\"reason\":\"Course staff\"}", caller);
            case "WhitelistController#listRequests" -> call("GET", "/api/users/whitelist/requests", null, caller);
            case "WhitelistController#resolve" -> call("PATCH", "/api/users/whitelist/requests/" + target,
                    "{\"approve\":true}", caller);
            case "StaffInvitationAdminController#revoke" -> call("DELETE",
                    "/api/users/staff-invitations/" + target, null, caller);
            case "StaffInvitationAdminController#resend" -> call("POST",
                    "/api/users/staff-invitations/" + target + "/resend", null, caller);
            case "InvitationAdminController#revoke" -> call("DELETE",
                    "/api/users/invitations?course_cohort_id=" + target, null, caller);
            case "AccessHistoryController#userHistory" -> call("GET",
                    "/api/users/" + target + "/access-history", null, caller);
            case "AuditController#list" -> call("GET", "/api/users/admin/audit", null, caller);
            case "AdminStatsController#stats" -> call("GET", "/api/users/admin/stats", null, caller);
            case "PlatformStatsController#stats" -> call("GET", "/api/users/platform/stats", null, caller);
            case "RequestCollectionController#list" -> call("GET", "/api/users/whitelist/requests/paged", null,
                    caller);
            case "RequestCollectionController#summary" -> call("GET", "/api/users/whitelist/requests/summary", null,
                    caller);
            case "LegalAdminController#termsAudit" -> call("GET", "/api/users/admin/legal/terms-audit", null, caller);
            case "LegalAdminController#list" -> call("GET", "/api/users/admin/legal/terms-versions", null, caller);
            case "LegalAdminController#getSettings" -> call("GET", "/api/users/admin/legal/settings", null, caller);
            case "LegalAdminController#create" -> call("POST", "/api/users/admin/legal/terms-versions",
                    "{\"version_code\":\"v9.9.9\",\"sections\":{\"STUDENT\":{\"intro\":\"x\"}},"
                            + "\"change_summary\":{\"es\":\"x\"}}", caller);
            case "LegalAdminController#edit" -> call("PATCH", "/api/users/admin/legal/terms-versions/" + target,
                    "{\"sections\":{\"STUDENT\":{\"intro\":\"x\"}},\"change_summary\":{\"es\":\"x\"}}",
                    caller);
            case "LegalAdminController#schedule" -> call("POST",
                    "/api/users/admin/legal/terms-versions/" + target + "/schedule",
                    "{\"effective_from\":\"2030-01-01T00:00:00Z\"}", caller);
            case "LegalAdminController#cancel" -> call("POST",
                    "/api/users/admin/legal/terms-versions/" + target + "/cancel", null, caller);
            case "LegalAdminController#delete" -> call("DELETE",
                    "/api/users/admin/legal/terms-versions/" + target, null, caller);
            case "LegalAdminController#updateSettings" -> call("PATCH", "/api/users/admin/legal/settings",
                    "{\"min_days_between_versions\":1,\"fallback_locale\":\"es\"}", caller);
            default -> throw new IllegalArgumentException("No HTTP request defined for " + endpoint);
        };
        return response.status() == 403 && response.body().contains(ACCESS_DENIED);
    }

    private String capabilities(UUID caller) throws Exception {
        Response response = call("GET", "/api/users/me/capabilities", null, caller);
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    private Response call(String method, String path, String body, UUID caller) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "STUDENT")
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        HttpResponse<String> response = HttpClient.newHttpClient().send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body());
    }

    private record Response(int status, String body) { }
}
