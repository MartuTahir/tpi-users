package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** HTTP coverage for platform pack administration, scoped defaults, and account creation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformPackDefaultsApiIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired PermissionPackRepository packs;
    @Autowired UserPackAssignmentRepository assignments;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initial;
    @Autowired ObjectMapper mapper;
    @MockitoBean BackofficeParameterClient backoffice;

    private UUID organization;
    private UUID organizationAdmin;
    private UUID platformAdmin;

    /** Role defaults are global per scope: retire them so later tests start from the factory state. */
    @AfterEach
    void clearRoleDefaults() {
        packs.findAll().stream().filter(pack -> pack.getDefaultForRole() != null).forEach(pack -> {
            pack.delete(Instant.now());
            packs.save(pack);
        });
    }

    @BeforeEach
    void setUp() {
        seeder.seed();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        organization = organizations.save(Organization.create("p" + suffix, "Pack org " + suffix)).getId();
        organizationAdmin = account(organization, Role.ADMIN);
        initial.give(organizationAdmin, FactoryPack.ORG_ADMIN);
        platformAdmin = account(null, Role.ADMIN);
        initial.give(platformAdmin, FactoryPack.PLATFORM_SUPER_ADMIN);
    }

    private UUID account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                "pack-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        user.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private HttpResponse<String> call(UUID caller, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher)
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");
        UUID organizationId = users.findById(caller).orElseThrow().getOrganizationId();
        if (organizationId != null) {
            request.header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> createPack(UUID actor, String path, String name, String permission)
            throws IOException, InterruptedException {
        return call(actor, "POST", path, """
                {"name":"%s","permissions":["%s"]}
                """.formatted(name, permission));
    }

    private String packId(HttpResponse<String> response) throws IOException {
        return mapper.readTree(response.body()).path("id").asText();
    }

    private String type(HttpResponse<String> response) throws IOException {
        return mapper.readTree(response.body()).path("type").asText();
    }

    private JsonNode item(JsonNode items, String id) {
        for (JsonNode item : items) {
            if (id.equals(item.path("id").asText())) {
                return item;
            }
        }
        throw new AssertionError("missing pack " + id);
    }

    @Test
    void platformPacksAreWritableOnlyWithTheirPermissionAndFactoryPacksStayReadOnly() throws Exception {
        HttpResponse<String> created = createPack(platformAdmin, "/api/users/platform/packs", "platform-readers",
                "platform.access.read");
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode createdPack = mapper.readTree(created.body());
        assertThat(createdPack.path("holder_kind").asText()).isEqualTo("PLATFORM");
        assertThat(createdPack.path("kind").asText()).isEqualTo("CUSTOM");
        String customId = createdPack.path("id").asText();

        HttpResponse<String> updated = call(platformAdmin, "PUT", "/api/users/platform/packs/" + customId,
                "{\"name\":\"Platform readers\",\"description\":\"Updated\"}");
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(updated.body()).path("name").asText()).isEqualTo("Platform readers");

        HttpResponse<String> wrongScope = call(platformAdmin, "PUT",
                "/api/users/platform/packs/" + customId + "/permissions",
                "{\"permissions\":[\"users.users.read\"]}");
        assertThat(wrongScope.statusCode()).isEqualTo(422);
        assertThat(type(wrongScope)).endsWith("permission-wrong-scope");
        HttpResponse<String> wrongScopeCreate = createPack(platformAdmin, "/api/users/platform/packs",
                "platform-invalid-scope", "users.users.read");
        assertThat(wrongScopeCreate.statusCode()).isEqualTo(422);
        assertThat(type(wrongScopeCreate)).endsWith("permission-wrong-scope");

        UUID readOnly = account(null, Role.ADMIN);
        grants.saveAndFlush(UserPermissionGrant.of(readOnly, UsersPermissions.PLATFORM_ACCESS_READ,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));
        assertThat(createPack(readOnly, "/api/users/platform/packs", "read-only-writer", "platform.access.read")
                .statusCode()).isEqualTo(403);
        assertThat(createPack(organizationAdmin, "/api/users/platform/packs", "org-platform-writer",
                "platform.access.read").statusCode()).isEqualTo(403);

        UUID factoryPack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN")
                .orElseThrow().getId();
        HttpResponse<String> factoryUpdate = call(platformAdmin, "PUT", "/api/users/platform/packs/" + factoryPack,
                "{\"name\":\"Changed factory\",\"description\":null}");
        HttpResponse<String> factoryDelete = call(platformAdmin, "DELETE",
                "/api/users/platform/packs/" + factoryPack, null);
        assertThat(factoryUpdate.statusCode()).isEqualTo(404);
        assertThat(factoryDelete.statusCode()).isEqualTo(404);
        assertThat(type(factoryUpdate)).isEqualTo(type(factoryDelete));

        HttpResponse<String> orgPack = createPack(organizationAdmin, "/api/users/packs", "org-readers",
                "users.users.read");
        String orgPackId = packId(orgPack);
        HttpResponse<String> crossScope = call(platformAdmin, "PUT", "/api/users/platform/packs/" + orgPackId,
                "{\"name\":\"Cross scope\",\"description\":null}");
        HttpResponse<String> missing = call(platformAdmin, "PUT", "/api/users/platform/packs/" + UUID.randomUUID(),
                "{\"name\":\"Missing\",\"description\":null}");
        assertThat(crossScope.statusCode()).isEqualTo(404);
        assertThat(type(crossScope)).isEqualTo(type(missing));

        assignments.saveAndFlush(UserPackAssignment.of(platformAdmin, UUID.fromString(customId), null,
                Instant.now()));
        assertThat(call(platformAdmin, "DELETE", "/api/users/platform/packs/" + customId, null).statusCode())
                .isEqualTo(409);
        assignments.deleteById(new UserPackAssignment.Key(platformAdmin, UUID.fromString(customId)));
        assertThat(call(platformAdmin, "DELETE", "/api/users/platform/packs/" + customId, null).statusCode())
                .isEqualTo(204);
    }

    @Test
    void aPlatformPackNameIsUniqueWhenCreatedAndWhenRenamed() throws Exception {
        String path = "/api/users/platform/packs";
        String firstName = "platform-first-" + UUID.randomUUID().toString().substring(0, 8);
        String firstId = packId(createPack(platformAdmin, path, firstName, "platform.access.read"));
        String secondId = packId(createPack(platformAdmin, path, firstName + "-second", "platform.access.read"));

        HttpResponse<String> repeatedCreate = createPack(platformAdmin, path, firstName.toUpperCase(Locale.ROOT),
                "platform.access.read");
        HttpResponse<String> repeatedRename = call(platformAdmin, "PUT", path + "/" + secondId,
                "{\"name\":\"" + firstName + "\",\"description\":null}");
        HttpResponse<String> keptName = call(platformAdmin, "PUT", path + "/" + firstId,
                "{\"name\":\"" + firstName + "\",\"description\":\"Kept\"}");

        assertThat(repeatedCreate.statusCode()).isEqualTo(409);
        assertThat(type(repeatedCreate)).endsWith("permission-pack-name-taken");
        assertThat(repeatedRename.statusCode()).isEqualTo(409);
        assertThat(type(repeatedRename)).endsWith("permission-pack-name-taken");
        assertThat(keptName.statusCode()).isEqualTo(200);
    }

    @Test
    void defaultsAreUniquePerRoleAndScopeAndOnlyApplyToNewAccounts() throws Exception {
        UUID existingOrganizationAccount = account(organization, Role.ADMIN);
        initial.forNewAccount(existingOrganizationAccount, organization, Role.ADMIN);
        HttpResponse<String> orgFirst = createPack(organizationAdmin, "/api/users/packs", "org-default-first",
                "users.users.read");
        HttpResponse<String> orgSecond = createPack(organizationAdmin, "/api/users/packs", "org-default-second",
                "users.users.read");
        String orgFirstId = packId(orgFirst);
        String orgSecondId = packId(orgSecond);

        assertThat(call(organizationAdmin, "PUT", "/api/users/packs/" + orgFirstId + "/default",
                "{\"default_for_role\":\"ADMIN\"}").statusCode()).isEqualTo(200);
        assertThat(call(organizationAdmin, "PUT", "/api/users/packs/" + orgSecondId + "/default",
                "{\"default_for_role\":\"ADMIN\"}").statusCode()).isEqualTo(200);
        assertThat(packs.findById(UUID.fromString(orgFirstId)).orElseThrow().getDefaultForRole()).isNull();
        assertThat(packs.findById(UUID.fromString(orgSecondId)).orElseThrow().getDefaultForRole()).isEqualTo("ADMIN");
        assertThat(assignments.findByUserId(existingOrganizationAccount).stream()
                .map(UserPackAssignment::getPackId).toList()).doesNotContain(UUID.fromString(orgSecondId));
        JsonNode organizationPackList = mapper.readTree(call(organizationAdmin, "GET", "/api/users/packs", null)
                .body());
        assertThat(item(organizationPackList, orgSecondId).path("default_for_role").asText()).isEqualTo("ADMIN");

        UUID withoutPackWrite = account(organization, Role.GESTOR);
        initial.forRole(withoutPackWrite, Role.GESTOR);
        assertThat(call(withoutPackWrite, "PUT", "/api/users/packs/" + orgSecondId + "/default",
                "{\"default_for_role\":\"ADMIN\"}").statusCode()).isEqualTo(403);

        UUID otherOrganization = organizations.save(Organization.create("r" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 10), "Other defaults org")).getId();
        UUID otherAdmin = account(otherOrganization, Role.ADMIN);
        initial.give(otherAdmin, FactoryPack.ORG_ADMIN);
        String foreignPackId = packId(createPack(otherAdmin, "/api/users/packs", "foreign-default",
                "users.users.read"));
        HttpResponse<String> otherOrganizationDefault = call(otherAdmin, "PUT",
                "/api/users/packs/" + foreignPackId + "/default", "{\"default_for_role\":\"ADMIN\"}");
        assertThat(otherOrganizationDefault.statusCode()).isEqualTo(200);
        assertThat(packs.findById(UUID.fromString(foreignPackId)).orElseThrow().getDefaultForRole())
                .isEqualTo("ADMIN");
        assertThat(packs.findById(UUID.fromString(orgSecondId)).orElseThrow().getDefaultForRole())
                .isEqualTo("ADMIN");
        HttpResponse<String> foreignDefault = call(organizationAdmin, "PUT",
                "/api/users/packs/" + foreignPackId + "/default", "{\"default_for_role\":\"ADMIN\"}");
        assertThat(foreignDefault.statusCode()).isEqualTo(404);

        HttpResponse<String> platformOnOrganizationPack = call(platformAdmin, "PUT",
                "/api/users/platform/packs/" + orgSecondId + "/default",
                "{\"default_for_role\":\"PLATFORM_SUPER_ADMIN\"}");
        assertThat(platformOnOrganizationPack.statusCode()).isEqualTo(404);

        UUID existingPlatformAccount = account(null, Role.ADMIN);
        initial.forNewAccount(existingPlatformAccount, null, Role.ADMIN);
        HttpResponse<String> platformFirst = createPack(platformAdmin, "/api/users/platform/packs",
                "platform-default-first", "platform.access.read");
        HttpResponse<String> platformSecond = createPack(platformAdmin, "/api/users/platform/packs",
                "platform-default-second", "platform.access.read");
        String platformFirstId = packId(platformFirst);
        String platformSecondId = packId(platformSecond);
        assertThat(call(platformAdmin, "PUT", "/api/users/platform/packs/" + platformFirstId + "/default",
                "{\"default_for_role\":\"PLATFORM_SUPER_ADMIN\"}").statusCode()).isEqualTo(200);
        assertThat(call(platformAdmin, "PUT", "/api/users/platform/packs/" + platformSecondId + "/default",
                "{\"default_for_role\":\"PLATFORM_SUPER_ADMIN\"}").statusCode()).isEqualTo(200);
        assertThat(packs.findById(UUID.fromString(platformFirstId)).orElseThrow().getDefaultForRole()).isNull();
        assertThat(packs.findById(UUID.fromString(platformSecondId)).orElseThrow().getDefaultForRole())
                .isEqualTo("PLATFORM_SUPER_ADMIN");
        assertThat(assignments.findByUserId(existingPlatformAccount).stream()
                .map(UserPackAssignment::getPackId).toList()).doesNotContain(UUID.fromString(platformSecondId));
        HttpResponse<String> organizationOnPlatformPack = call(organizationAdmin, "PUT",
                "/api/users/packs/" + platformSecondId + "/default", "{\"default_for_role\":\"ADMIN\"}");
        assertThat(organizationOnPlatformPack.statusCode()).isEqualTo(404);
        JsonNode platformPackList = mapper.readTree(call(platformAdmin, "GET", "/api/users/platform/packs", null)
                .body());
        assertThat(item(platformPackList, platformSecondId).path("default_for_role").asText())
                .isEqualTo("PLATFORM_SUPER_ADMIN");

        String platformRequest = "{\"first_names\":\"New\",\"last_names\":\"Platform\","
                + "\"email\":\"new-platform-" + UUID.randomUUID() + "@example.edu\"}";
        HttpResponse<String> platformCreated = call(platformAdmin, "POST", "/api/users/platform/accounts",
                platformRequest);
        assertThat(platformCreated.statusCode()).isEqualTo(201);
        UUID createdPlatformAccount = UUID.fromString(mapper.readTree(platformCreated.body()).path("id").asText());
        assertThat(assignments.findByUserId(createdPlatformAccount).stream().map(UserPackAssignment::getPackId))
                .contains(UUID.fromString(platformSecondId));

        when(backoffice.fetchDomainParameter(organization))
                .thenReturn(Optional.of(new ParameterValue(List.of("utn.edu.ar"), 1)));
        String orgRequest = "{\"first_names\":\"New\",\"last_names\":\"Admin\","
                + "\"email\":\"new-org-" + UUID.randomUUID() + "@utn.edu.ar\","
                + "\"password\":\"ValidPassphrase-123!\"}";
        HttpResponse<String> orgCreated = call(organizationAdmin, "POST", "/api/users", orgRequest);
        assertThat(orgCreated.statusCode()).isEqualTo(200);
        UUID createdOrganizationAccount = UUID.fromString(mapper.readTree(orgCreated.body()).path("id").asText());
        HttpResponse<String> access = call(organizationAdmin, "GET",
                "/api/users/access/" + createdOrganizationAccount, null);
        assertThat(access.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(access.body()).path("packs").toString()).contains(orgSecondId);

        HttpResponse<String> platformAccess = call(platformAdmin, "GET",
                "/api/users/platform/accounts/" + createdPlatformAccount + "/access", null);
        assertThat(platformAccess.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(platformAccess.body()).path("packs").toString()).contains(platformSecondId);
    }
}
