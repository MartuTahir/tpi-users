package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantPermissionChecker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The endpoint a service asks, the capabilities of the caller, and the support
 * adapter, all over the real filter chain with the identity headers a gateway
 * would send.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PermissionsEndpointIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired UserPackAssignmentRepository assignments;
    @Autowired PermissionPackRepository packs;
    @Autowired EffectivePermissionService effective;
    @Autowired UsersAuthorization authorization;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initial;
    @Autowired ObjectMapper objectMapper;
    @Autowired SupportGrantPermissionChecker supportChecker;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog catalog;

    private UUID organizationId;
    private UUID professor;

    @BeforeEach
    void setUp() {
        seeder.seed();
        String slug = "e" + UUID.randomUUID().toString().substring(0, 8);
        organizationId = organizations.save(Organization.create(slug, "Org " + slug)).getId();
        professor = account(organizationId, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);
    }

    private UUID account(UUID organization, Role role) {
        User user = User.createForOrganization(organization, "Test", "Account",
                "e-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        user.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private HttpResponse<String> get(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path)).GET();
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> asService(UUID id, String scopes) throws IOException, InterruptedException {
        return get("/api/users/internal/authz/users/" + id + "/permissions",
                IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.SERVICE_SCOPES, scopes, IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
    }

    private HttpResponse<String> asUnscopedService(UUID id, String scopes) throws IOException, InterruptedException {
        return get("/api/users/internal/authz/users/" + id + "/permissions",
                IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.SERVICE_SCOPES, scopes);
    }

    private HttpResponse<String> asPerson(UUID caller, String path) throws IOException, InterruptedException {
        return get(path, IdentityHeaders.PRINCIPAL_TYPE, "user", IdentityHeaders.USER_ID, caller.toString(),
                IdentityHeaders.USER_ROLES, "PROFESSOR");
    }

    // What the PROFESSOR factory pack gives an organization account: the pack, narrowed to the permissions
    // the catalogue defines for organizations (the snapshot drops every other one).
    private List<String> professorPackPermissions() {
        return FactoryPack.PROFESSOR.permissions().stream()
                .filter(code -> catalog.find(code)
                        .filter(entry -> AccountKind.ORGANIZATION.scope().equals(entry.scope())).isPresent())
                .toList();
    }

    private List<String> permissions(JsonNode body) {
        List<String> codes = new ArrayList<>();
        body.get("permissions").forEach(node -> codes.add(node.asText()));
        return codes;
    }

    @Test
    void aServiceWithTheScopeReadsTheEffectivePermissionsOfAnAccount() throws Exception {
        HttpResponse<String> response = asService(professor, "MS,users.authz.read");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("user_id").asText()).isEqualTo(professor.toString());
        assertThat(body.get("organization_id").asText()).isEqualTo(organizationId.toString());
        assertThat(body.get("version").asLong()).isPositive();
        assertThat(permissions(body)).containsExactlyInAnyOrderElementsOf(professorPackPermissions());
    }

    @Test
    void anUnscopedServiceResolvesAccountsAcrossOrganizationsAndGetsEachTargetOrganization() throws Exception {
        String slug = "e" + UUID.randomUUID().toString().substring(0, 8);
        UUID organizationB = organizations.save(Organization.create(slug, "Org " + slug)).getId();
        UUID professorB = account(organizationB, Role.PROFESSOR);
        initial.forRole(professorB, Role.PROFESSOR);
        UUID platformAccount = account(null, Role.ADMIN);

        HttpResponse<String> responseA = asUnscopedService(professor, "MS,users.authz.read");
        HttpResponse<String> responseB = asUnscopedService(professorB, "MS,users.authz.read");
        HttpResponse<String> platformResponse = asUnscopedService(platformAccount, "MS,users.authz.read");

        assertThat(responseA.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(responseA.body()).get("organization_id").asText())
                .isEqualTo(organizationId.toString());
        assertThat(responseB.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(responseB.body()).get("organization_id").asText())
                .isEqualTo(organizationB.toString());
        assertThat(platformResponse.statusCode()).isEqualTo(200);
        JsonNode platformBody = objectMapper.readTree(platformResponse.body());
        assertThat(platformBody.has("organization_id")).isTrue();
        assertThat(platformBody.get("organization_id").isNull()).isTrue();
    }

    @Test
    void aServiceWithoutTheScopeIsRefused() throws Exception {
        assertThat(asService(professor, "MS,users.profile.read").statusCode()).isEqualTo(403);
    }

    @Test
    void aPersonCannotUseTheInternalEndpoint() throws Exception {
        assertThat(asPerson(professor, "/api/users/internal/authz/users/" + professor + "/permissions")
                .statusCode()).isEqualTo(403);
    }

    @Test
    void anUnknownAccountIsNotFound() throws Exception {
        assertThat(asService(UUID.randomUUID(), "MS,users.authz.read").statusCode()).isEqualTo(404);
    }

    @Test
    void aDeactivatedAccountAnswersAnEmptyList() throws Exception {
        UUID gestor = account(organizationId, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);
        User user = users.findById(gestor).orElseThrow();
        user.forceStatusForTest(AccountStatus.DEACTIVATED);
        users.saveAndFlush(user);

        JsonNode body = objectMapper.readTree(asService(gestor, "MS,users.authz.read").body());

        assertThat(permissions(body)).isEmpty();
    }

    @Test
    void aPersonReadsTheirOwnCapabilitiesAndAServiceCannot() throws Exception {
        JsonNode body = objectMapper.readTree(asPerson(professor, "/api/users/me/capabilities").body());

        assertThat(body.get("user_id").asText()).isEqualTo(professor.toString());
        assertThat(permissions(body)).containsExactlyInAnyOrderElementsOf(professorPackPermissions());
        assertThat(get("/api/users/me/capabilities", IdentityHeaders.PRINCIPAL_TYPE, "service",
                IdentityHeaders.SERVICE_ID, "course-service", IdentityHeaders.SERVICE_SCOPES,
                "MS,users.authz.read").statusCode()).isEqualTo(403);
    }

    @Test
    void persistedPermissionsOfTheWrongScopeNeverReachSnapshotsOrEndpoints() throws Exception {
        UUID platformAccount = account(null, Role.ADMIN);
        UUID platformPack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN")
                .orElseThrow().getId();
        UUID organizationPack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ORG_ADMIN")
                .orElseThrow().getId();
        assignments.saveAndFlush(UserPackAssignment.of(professor, platformPack, null, Instant.now()));
        assignments.saveAndFlush(UserPackAssignment.of(platformAccount, organizationPack, null, Instant.now()));
        grants.saveAndFlush(UserPermissionGrant.of(professor, UsersPermissions.PLATFORM_ACCESS_READ,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        grants.saveAndFlush(UserPermissionGrant.of(platformAccount, UsersPermissions.USERS_READ,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));

        assertThat(effective.snapshot(professor).orElseThrow().permissions())
                .contains(UsersPermissions.DIRECTORY_READ).doesNotContain(UsersPermissions.PLATFORM_ACCESS_READ);
        assertThat(effective.snapshot(platformAccount).orElseThrow().permissions())
                .doesNotContain(UsersPermissions.USERS_READ);
        assertThat(authorization.allowed(UsernamePasswordAuthenticationToken.authenticated(
                new GatewayPrincipal("user", professor, null), null, List.of()),
                UsersPermissions.PLATFORM_ACCESS_READ)).isFalse();
        HttpResponse<String> capabilities = asPerson(professor, "/api/users/me/capabilities");
        assertThat(capabilities.statusCode()).isEqualTo(200);
        assertThat(permissions(objectMapper.readTree(capabilities.body())))
                .doesNotContain(UsersPermissions.PLATFORM_ACCESS_READ);

        HttpResponse<String> organizationAuthz = asService(professor, "MS,users.authz.read");
        assertThat(organizationAuthz.statusCode()).isEqualTo(200);
        assertThat(permissions(objectMapper.readTree(organizationAuthz.body())))
                .doesNotContain(UsersPermissions.PLATFORM_ACCESS_READ);

        HttpResponse<String> platformAuthz = asUnscopedService(platformAccount, "MS,users.authz.read");
        assertThat(platformAuthz.statusCode()).isEqualTo(200);
        assertThat(permissions(objectMapper.readTree(platformAuthz.body())))
                .doesNotContain(UsersPermissions.USERS_READ);
    }

    @Test
    void supportGrantsNeedThePlatformSupportPermissions() {
        UUID superAdmin = account(null, Role.ADMIN);
        UUID plainPlatform = account(null, Role.ADMIN);
        grants.saveAndFlush(UserPermissionGrant.of(superAdmin, UsersPermissions.PLATFORM_SUPPORT_ACCESS,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        grants.saveAndFlush(UserPermissionGrant.of(superAdmin, UsersPermissions.PLATFORM_SUPPORT_WRITE,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));

        assertThatCode(() -> supportChecker.requireManage(superAdmin)).doesNotThrowAnyException();
        assertThatCode(() -> supportChecker.requireUse(superAdmin, organizationId)).doesNotThrowAnyException();
        assertThatThrownBy(() -> supportChecker.requireManage(plainPlatform)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> supportChecker.requireUse(plainPlatform, organizationId))
                .isInstanceOf(ApiException.class);
    }
}
