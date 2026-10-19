package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** HTTP integration coverage for platform account lifecycle and access. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformAccountApiIT extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    UserRepository users;

    @Autowired
    UserPermissionGrantRepository grants;

    @Autowired
    UserPackAssignmentRepository assignments;

    @Autowired
    PermissionPackRepository packs;

    @Autowired
    FactoryPackSeeder seeder;

    @Autowired
    InitialPackAssignment initialPacks;

    @Autowired
    ObjectMapper mapper;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void createListSuspendAndReactivateUsePlatformAccountPermissions() throws Exception {
        UUID creator = platformAccount(Set.of("platform.account.write"));
        String request = "{\"first_names\":\"Ada\",\"last_names\":\"Lovelace\","
                + "\"email\":\"platform-" + UUID.randomUUID() + "@example.edu\"}";

        HttpResponse<String> created = call(creator, "POST", "/api/users/platform/accounts", request);
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode body = mapper.readTree(created.body());
        UUID newId = UUID.fromString(body.path("id").asText());
        assertThat(body.path("temporary_password").asText()).isNotBlank();
        assertThat(body.path("must_change_password").asBoolean()).isTrue();
        User createdUser = users.findById(newId).orElseThrow();
        assertThat(createdUser.getOrganizationId()).isNull();
        assertThat(createdUser.mustChangePassword()).isTrue();
        assertThat(assignments.findByUserId(newId)).isEmpty();

        assertProblem(call(creator, "GET", "/api/users/platform/accounts?page=0&size=20", null),
                403, "access-denied");
        UUID reader = platformAccount(Set.of("platform.account.read"));
        HttpResponse<String> page = call(reader, "GET", "/api/users/platform/accounts?page=0&size=20", null);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(page.body()).path("items").findValuesAsText("id")).contains(newId.toString());

        assertThat(call(creator, "POST", "/api/users/platform/accounts/" + newId + "/suspend", null)
                .statusCode()).isEqualTo(204);
        assertThat(users.findById(newId).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.SUSPENDED);
        assertThat(call(creator, "POST", "/api/users/platform/accounts/" + newId + "/reactivate", null)
                .statusCode()).isEqualTo(204);
        assertThat(users.findById(newId).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void platformAccountSearchReturnsPagedNameEmailRoleAndStatus() throws Exception {
        UUID creator = platformAccount(Set.of("platform.account.write"));
        String search = "platform-search-" + UUID.randomUUID();
        String email = search + "@example.edu";
        String request = "{\"first_names\":\"Ada\",\"last_names\":\"Searchable\","
                + "\"email\":\"" + email + "\"}";
        HttpResponse<String> created = call(creator, "POST", "/api/users/platform/accounts", request);
        assertThat(created.statusCode()).isEqualTo(201);
        UUID targetId = UUID.fromString(mapper.readTree(created.body()).path("id").asText());

        UUID reader = platformAccount(Set.of("platform.account.read"));
        HttpResponse<String> response = call(reader, "GET",
                "/api/users/platform/accounts?q=" + search + "&page=0&size=1", null);
        JsonNode body = mapper.readTree(response.body());
        JsonNode item = body.path("items").get(0);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.path("page").asInt()).isZero();
        assertThat(body.path("size").asInt()).isEqualTo(1);
        assertThat(body.path("total_elements").asLong()).isEqualTo(1);
        assertThat(body.path("total_pages").asInt()).isEqualTo(1);
        assertThat(item.path("id").asText()).isEqualTo(targetId.toString());
        assertThat(item.path("first_names").asText()).isEqualTo("Ada");
        assertThat(item.path("last_names").asText()).isEqualTo("Searchable");
        assertThat(item.path("email").asText()).isEqualTo(email);
        assertThat(item.path("role").asText()).isEqualTo("ADMIN");
        assertThat(item.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(item.path("organization_id").isNull()).isTrue();
    }

    @Test
    void platformAccessIncludesAccountSummaryAndPlatformRoleSources() throws Exception {
        UUID actor = platformAccount(Set.of("platform.access.read", "platform.account.read"));
        User target = platformAccountUser();
        initialPacks.give(target.getId(), FactoryPack.PLATFORM_SUPER_ADMIN);

        HttpResponse<String> response = call(actor, "GET", "/api/users/platform/accounts/"
                + target.getId() + "/access", null);
        JsonNode body = mapper.readTree(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.path("account").path("display_name").asText()).isEqualTo("Platform Operator");
        assertThat(body.path("account").path("email").asText()).startsWith("platform-");
        assertThat(body.path("account").path("role").asText()).isEqualTo("PLATFORM_SUPER_ADMIN");
        assertThat(body.path("sources").path("platform.organization.read").findValuesAsText("type"))
                .contains("ROLE_PACK");
    }

    @Test
    void theLastSuperAdminCannotRemoveItsPackOrSuspendItself() throws Exception {
        User actor = platformAccountUser();
        initialPacks.give(actor.getId(), FactoryPack.PLATFORM_SUPER_ADMIN);
        UUID packId = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN")
                .orElseThrow().getId();
        List<UUID> otherActiveAdmins = assignments.findUserIdsByPackId(packId).stream()
                .filter(id -> !id.equals(actor.getId()))
                .filter(id -> users.findById(id).map(user -> user.getOrganizationId() == null
                        && user.getAccountStatus() == AccountStatus.ACTIVE
                        && user.getDeletedAt() == null).orElse(false))
                .toList();
        for (UUID otherAdmin : otherActiveAdmins) {
            assertThat(call(actor.getId(), "DELETE", "/api/users/platform/accounts/" + otherAdmin
                    + "/packs/" + packId, null).statusCode()).isEqualTo(204);
        }
        try {
            assertProblem(call(actor.getId(), "DELETE", "/api/users/platform/accounts/" + actor.getId()
                    + "/packs/" + packId, null), 409, "last-admin");
            assertThat(assignments.existsById(new UserPackAssignment.Key(actor.getId(), packId))).isTrue();
            HttpResponse<String> suspend = call(actor.getId(), "POST",
                    "/api/users/platform/accounts/" + actor.getId() + "/suspend", null);
            assertProblem(suspend, 409, "last-admin");
            assertThat(users.findById(actor.getId()).orElseThrow().getAccountStatus())
                    .isEqualTo(AccountStatus.ACTIVE);
        } finally {
            for (UUID otherAdmin : otherActiveAdmins) {
                assertThat(call(actor.getId(), "PUT", "/api/users/platform/accounts/" + otherAdmin
                        + "/packs/" + packId, null).statusCode()).isEqualTo(204);
            }
        }
    }

    private UUID platformAccount(Set<String> permissions) {
        User account = platformAccountUser();
        for (String permission : permissions) {
            grants.saveAndFlush(UserPermissionGrant.of(account.getId(), permission,
                    UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        }
        return account.getId();
    }

    private User platformAccountUser() {
        User user = User.createForOrganization(null, "Platform", "Operator",
                "platform-" + UUID.randomUUID() + "@example.edu", "$2a$12$h", Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private HttpResponse<String> call(UUID caller, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher);
        if (caller != null) {
            request.header(IdentityHeaders.PRINCIPAL_TYPE, "user").header(IdentityHeaders.USER_ID, caller.toString())
                    .header(IdentityHeaders.USER_ROLES, "ADMIN");
        }
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, "application/json");
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response, int status, String typeSuffix) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .startsWith("application/problem+json");
        assertThat(mapper.readTree(response.body()).path("type").asText()).endsWith(typeSuffix);
    }
}
