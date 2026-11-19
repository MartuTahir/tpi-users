package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.springframework.test.context.TestPropertySource;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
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

/** End-to-end permission changes through real HTTP, services and repositories. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Permission-only decisions, never the role header; a 1 ms cache so a grant or a revocation shows at once.
@TestPropertySource(properties = {"authz.mode=on", "authz.cache.ttl=1ms"})
class UsersAuthorizationFlowIT extends AbstractIntegrationTest {

    @LocalServerPort private int port;
    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private PermissionAdministration administration;

    @Test
    void grantsDenialsAndRevocationChangeRealEndpointAccess() throws Exception {
        seeder.seed();
        UUID organizationId = organizations.saveAndFlush(Organization.create(
                "m23-" + UUID.randomUUID().toString().substring(0, 8), "M23 authorization flow")).getId();
        UUID administrator = account(organizationId, Role.ADMIN);
        UUID professor = account(organizationId, Role.PROFESSOR);
        UUID manager = account(organizationId, Role.GESTOR);
        initial.give(administrator, FactoryPack.ORG_ADMIN);
        initial.forRole(professor, Role.PROFESSOR);
        initial.forRole(manager, Role.GESTOR);

        String history = "/api/users/" + manager + "/access-history";
        assertThat(get(history, professor, Role.PROFESSOR, organizationId)).isEqualTo(403);
        administration.addPermission(administrator, professor, UsersPermissions.ACCESS_HISTORY_READ);
        assertThat(get(history, professor, Role.PROFESSOR, organizationId)).isEqualTo(200);
        administration.clearPermission(administrator, professor, UsersPermissions.ACCESS_HISTORY_READ);
        assertThat(get(history, professor, Role.PROFESSOR, organizationId)).isEqualTo(403);

        assertThat(get("/api/users", manager, Role.GESTOR, organizationId)).isEqualTo(200);
        administration.denyPermission(administrator, manager, UsersPermissions.DIRECTORY_READ);
        assertThat(get("/api/users", manager, Role.GESTOR, organizationId)).isEqualTo(403);
        administration.clearPermission(administrator, manager, UsersPermissions.DIRECTORY_READ);
        assertThat(get("/api/users", manager, Role.GESTOR, organizationId)).isEqualTo(200);
    }

    private UUID account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "M23", role.name(),
                "m23-" + UUID.randomUUID() + "@utn.edu.ar", "hash", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private int get(String path, UUID actor, Role role, UUID organizationId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, actor.toString())
                .header(IdentityHeaders.USER_ROLES, role.name())
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                .GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
