package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationRevocationService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** HTTP authorization matrix for every endpoint moved from role checks to permissions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Permission-only decisions, never the role header; a 1 ms cache so a grant or a revocation shows at once.
@TestPropertySource(properties = {"authz.mode=on", "authz.cache.ttl=1ms"})
class UsersAuthorizationMatrixIT extends AbstractIntegrationTest {

    private static final List<String> ROLES = List.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN");

    @LocalServerPort private int port;
    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private PermissionAdministration administration;
    @MockitoBean private OrganizationResourceGuard organizationGuard;
    @MockitoBean private UserService userService;
    @MockitoBean private WhitelistService whitelist;
    @MockitoBean private StaffInvitationTokenService staffTokens;
    @MockitoBean private InvitationRevocationService invitationRevocations;
    @MockitoBean private LoginHistoryService loginHistory;
    @MockitoBean private AuditQueryService audit;
    @MockitoBean private ar.edu.utn.frc.tup.p4.usersservice.users.services.AdminStatsService stats;
    @MockitoBean private ar.edu.utn.frc.tup.p4.usersservice.users.services.RequestCollectionService requestCollection;

    private UUID organizationId;
    private UUID targetId;
    private UUID grantAdministratorId;
    private Map<String, UUID> actors;

    @BeforeEach
    void prepareFactoryPackAccountsAndControllerStubs() {
        seeder.seed();
        organizationId = organizations.saveAndFlush(Organization.create(
                "m22-" + UUID.randomUUID().toString().substring(0, 8), "M22 authorization matrix")).getId();
        actors = new HashMap<>();
        for (String role : ROLES) {
            actors.put(role, persistAccount(Role.valueOf(role)));
            initial.forRole(actors.get(role), Role.valueOf(role));
        }
        targetId = actors.get("STUDENT");
        grantAdministratorId = persistAccount(Role.ADMIN);
        initial.give(grantAdministratorId, FactoryPack.ORG_ADMIN);

        when(organizationGuard.requireWritableOrganizationActor(any(GatewayPrincipal.class)))
                .thenReturn(organizationId);
        when(organizationGuard.requireReadableOrganization(any(GatewayPrincipal.class)))
                .thenReturn(organizationId);
        when(organizationGuard.requireReadableTenant(any(GatewayPrincipal.class))).thenReturn(organizationId);
        when(organizationGuard.requireWritableTarget(any(GatewayPrincipal.class), any(UUID.class)))
                .thenReturn(organizationId);
        when(organizationGuard.requireReadableTarget(any(GatewayPrincipal.class), any(UUID.class)))
                .thenReturn(organizationId);
        when(organizationGuard.requireProfileTarget(any(GatewayPrincipal.class), any(UUID.class)))
                .thenReturn(organizationId);

        when(userService.create(any(UUID.class), anyString(), anyString(), anyString(), anyString(), any(UUID.class)))
                .thenReturn(UUID.randomUUID());
        when(whitelist.add(any(UUID.class), anyString(), nullable(String.class))).thenReturn(UUID.randomUUID());
        when(whitelist.request(any(UUID.class), anyString(), anyString())).thenReturn(UUID.randomUUID());
        StaffInvitation invitation = mock(StaffInvitation.class);
        when(invitation.getState()).thenReturn(StaffInvitationState.ISSUED);
        when(invitation.getExpiresAt()).thenReturn(Instant.parse("2030-01-01T00:00:00Z"));
        when(staffTokens.findById(any(UUID.class))).thenReturn(Optional.of(invitation));
    }

    private UUID persistAccount(Role role) {
        User user = User.createForOrganization(organizationId, "Matrix", role.name(),
                "m22-" + UUID.randomUUID() + "@utn.edu.ar", "hash", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    @Test
    void factoryPackRolesKeepTheirPreviousHttpAccessForEveryMigratedEndpoint() throws Exception {
        for (String role : ROLES) {
            for (String endpoint : UsersRoleEquivalenceTest.PERMISSION_OF.keySet()) {
                int status = call(endpoint, actors.get(role), role);
                // Platform-only routes are closed to every organization role, whatever its previous role rule.
                boolean allowedBefore = UsersRoleEquivalenceTest.ROLES_OF.getOrDefault(endpoint, java.util.Set.of()).contains(role)
                        && !UsersRoleEquivalenceTest.isPlatformOnly(endpoint);
                if (allowedBefore) {
                    assertThat(status).as("%s as %s", endpoint, role).isBetween(200, 299);
                } else {
                    assertThat(status).as("%s as %s", endpoint, role).isEqualTo(403);
                }
            }
        }
    }

    @Test
    void aPermissionGrantAndDenialChangeTheHttpDecisionIndependentlyOfTheRoleHeader() throws Exception {
        UUID student = actors.get("STUDENT");
        assertThat(callUserDirectory(student, "STUDENT")).isEqualTo(403);

        administration.addPermission(grantAdministratorId, student, UsersPermissions.DIRECTORY_READ);
        assertThat(callUserDirectory(student, "STUDENT")).isEqualTo(200);

        administration.denyPermission(grantAdministratorId, student, UsersPermissions.DIRECTORY_READ);
        assertThat(callUserDirectory(student, "STUDENT")).isEqualTo(403);

        UUID professor = actors.get("PROFESSOR");
        administration.denyPermission(grantAdministratorId, professor, UsersPermissions.DIRECTORY_READ);
        assertThat(callUserDirectory(professor, "PROFESSOR")).isEqualTo(403);
    }

    private int callUserDirectory(UUID actorId, String role) throws Exception {
        return call("UserController#list", actorId, role);
    }

    private int call(String endpoint, UUID actorId, String role) throws Exception {
        RequestData data = request(endpoint);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + data.path()))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, actorId.toString())
                .header(IdentityHeaders.USER_ROLES, role)
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        if (data.body() == null) {
            builder.method(data.method(), HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(data.method(), HttpRequest.BodyPublishers.ofString(data.body()));
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private RequestData request(String endpoint) {
        UUID id = targetId;
        return switch (endpoint) {
            case "UserController#list" -> new RequestData("GET", "/api/users", null);
            case "UserCollectionController#list" -> new RequestData("GET", "/api/users/paged", null);
            case "UserController#adminContacts" -> new RequestData("GET", "/api/users/admin-contacts", null);
            case "UserController#create" -> new RequestData("POST", "/api/users",
                    "{\"first_names\":\"Test\",\"last_names\":\"Admin\","
                            + "\"email\":\"created@utn.edu.ar\",\"password\":\"Str0ng!Pass123\"}");
            case "UserController#deactivate" -> new RequestData("DELETE", "/api/users/" + id,
                    "{\"password\":\"current-password\",\"two_factor_code\":\"123456\","
                            + "\"username_confirmation\":\"student@utn.edu.ar\"}");
            case "UserController#changeRole" -> new RequestData("PATCH", "/api/users/" + id + "/role",
                    "{\"role\":\"PROFESSOR\"}");
            case "WhitelistController#add" -> new RequestData("POST", "/api/users/whitelist",
                    "{\"email\":\"staff@utn.edu.ar\"}");
            case "WhitelistController#remove" -> new RequestData("DELETE", "/api/users/whitelist/" + id, null);
            case "WhitelistController#list" -> new RequestData("GET", "/api/users/whitelist", null);
            case "WhitelistController#request" -> new RequestData("POST", "/api/users/whitelist/requests",
                    "{\"email\":\"request@utn.edu.ar\",\"reason\":\"Course staff\"}");
            case "WhitelistController#listRequests" -> new RequestData("GET", "/api/users/whitelist/requests", null);
            case "WhitelistController#resolve" -> new RequestData("PATCH", "/api/users/whitelist/requests/" + id,
                    "{\"approve\":true}");
            case "StaffInvitationAdminController#revoke" -> new RequestData("DELETE",
                    "/api/users/staff-invitations/" + id, null);
            case "StaffInvitationAdminController#resend" -> new RequestData("POST",
                    "/api/users/staff-invitations/" + id + "/resend", null);
            case "InvitationAdminController#revoke" -> new RequestData("DELETE",
                    "/api/users/invitations?course_cohort_id=" + id, null);
            case "AccessHistoryController#userHistory" -> new RequestData("GET",
                    "/api/users/" + id + "/access-history", null);
            case "AuditController#list" -> new RequestData("GET", "/api/users/admin/audit", null);
            case "AdminStatsController#stats" -> new RequestData("GET", "/api/users/admin/stats", null);
            case "PlatformStatsController#stats" -> new RequestData("GET", "/api/users/platform/stats", null);
            case "RequestCollectionController#list" -> new RequestData("GET",
                    "/api/users/whitelist/requests/paged", null);
            case "RequestCollectionController#summary" -> new RequestData("GET",
                    "/api/users/whitelist/requests/summary", null);
            case "LegalAdminController#termsAudit" -> new RequestData("GET",
                    "/api/users/admin/legal/terms-audit", null);
            case "LegalAdminController#list" -> new RequestData("GET", "/api/users/admin/legal/terms-versions", null);
            case "LegalAdminController#getSettings" -> new RequestData("GET", "/api/users/admin/legal/settings", null);
            case "LegalAdminController#create" -> new RequestData("POST", "/api/users/admin/legal/terms-versions",
                    "{\"version_code\":\"v9.9.9\",\"sections\":{\"STUDENT\":{\"intro\":\"x\"}},"
                            + "\"change_summary\":{\"es\":\"x\"}}");
            case "LegalAdminController#edit" -> new RequestData("PATCH",
                    "/api/users/admin/legal/terms-versions/" + id,
                    "{\"sections\":{\"STUDENT\":{\"intro\":\"x\"}},\"change_summary\":{\"es\":\"x\"}}");
            case "LegalAdminController#schedule" -> new RequestData("POST",
                    "/api/users/admin/legal/terms-versions/" + id + "/schedule",
                    "{\"effective_from\":\"2030-01-01T00:00:00Z\"}");
            case "LegalAdminController#cancel" -> new RequestData("POST",
                    "/api/users/admin/legal/terms-versions/" + id + "/cancel", null);
            case "LegalAdminController#delete" -> new RequestData("DELETE",
                    "/api/users/admin/legal/terms-versions/" + id, null);
            case "LegalAdminController#updateSettings" -> new RequestData("PATCH",
                    "/api/users/admin/legal/settings",
                    "{\"min_days_between_versions\":1,\"fallback_locale\":\"es\"}");
            default -> throw new IllegalArgumentException("No HTTP request defined for " + endpoint);
        };
    }

    private record RequestData(String method, String path, String body) { }
}
