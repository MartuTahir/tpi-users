package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The administration API end to end: real filter chain, real rules, the answers each rule has. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PermissionAdminApiIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired PermissionPackRepository packs;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initial;
    @Autowired ObjectMapper objectMapper;

    private UUID org;
    private UUID admin;
    private UUID student;

    @BeforeEach
    void setUp() {
        seeder.seed();
        String slug = "a" + UUID.randomUUID().toString().substring(0, 8);
        org = organizations.save(Organization.create(slug, "Org " + slug)).getId();
        admin = account(org, Role.ADMIN);
        initial.give(admin, FactoryPack.ORG_ADMIN);
        student = account(org, Role.STUDENT);
    }

    private UUID account(UUID organization, Role role) {
        User user = User.createForOrganization(organization, "Test", "Account",
                "api-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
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
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher)
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user").header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String type(HttpResponse<String> response) throws IOException {
        return objectMapper.readTree(response.body()).path("type").asText();
    }

    private JsonNode item(JsonNode items, String field, String value) {
        for (JsonNode item : items) {
            if (value.equals(item.path(field).asText())) {
                return item;
            }
        }
        throw new AssertionError("missing " + field + "=" + value);
    }

    @Test
    void anAdministratorBuildsAPackAssignsItAndTheCapabilitiesFollow() throws Exception {
        HttpResponse<String> created = call(admin, "POST", "/api/users/packs", """
                {"key":"readers","name":"Readers","description":"Read only","permissions":["users.users.read"]}""");
        assertThat(created.statusCode()).isEqualTo(201);
        String packId = objectMapper.readTree(created.body()).get("id").asText();

        assertThat(call(admin, "PUT", "/api/users/access/" + student + "/packs/" + packId, null).statusCode())
                .isEqualTo(204);

        JsonNode capabilities = objectMapper.readTree(call(student, "GET", "/api/users/me/capabilities", null).body());
        assertThat(capabilities.get("permissions")).hasSize(1);
        assertThat(capabilities.get("permissions").get(0).asText()).isEqualTo("users.users.read");
        JsonNode access = objectMapper.readTree(call(admin, "GET", "/api/users/access/" + student, null).body());
        assertThat(access.get("packs")).hasSize(1);
        assertThat(call(admin, "GET", "/api/users/packs", null).body()).contains("readers", "ORG_ADMIN", "STUDENT");
        JsonNode catalogue = objectMapper.readTree(call(admin, "GET", "/api/users/permissions/catalogue", null)
                .body());
        JsonNode packWrite = item(catalogue, "code", "users.pack.write");
        assertThat(packWrite.path("label").asText()).isEqualTo("Packs: crear y editar");
        assertThat(packWrite.path("label_en").asText()).isEqualTo(packWrite.path("label").asText());
        assertThat(packWrite.path("description_en").asText()).isEqualTo(packWrite.path("description").asText());
        assertThat(catalogue.findValuesAsText("code")).doesNotContain("platform.organization.write");
        JsonNode factoryPacks = objectMapper.readTree(call(admin, "GET", "/api/users/packs", null).body());
        JsonNode studentPack = item(factoryPacks, "key", "STUDENT");
        assertThat(studentPack.path("name_es").asText()).isEqualTo("Estudiante");
        assertThat(studentPack.path("name_en").asText()).isEqualTo("Student");
        assertThat(studentPack.path("description_es").asText()).isNotBlank();
        assertThat(studentPack.path("description_en").asText()).isNotBlank();
        assertThat(item(factoryPacks, "key", "readers").has("name_en")).isFalse();
    }

    @Test
    void eachBrokenRuleHasItsOwnAnswer() throws Exception {
        UUID adminPack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ORG_ADMIN").orElseThrow().getId();

        HttpResponse<String> escalation = call(student, "PUT",
                "/api/users/access/" + student + "/permissions/users.audit.read", "{\"effect\":\"ALLOW\"}");
        assertThat(escalation.statusCode()).isEqualTo(403);

        HttpResponse<String> lastAdmin = call(admin, "DELETE", "/api/users/access/" + admin + "/packs/" + adminPack,
                null);
        assertThat(lastAdmin.statusCode()).isEqualTo(409);
        assertThat(type(lastAdmin)).endsWith("last-org-admin");

        HttpResponse<String> wrongScope = call(admin, "PUT",
                "/api/users/access/" + student + "/permissions/platform.organization.write", "{\"effect\":\"ALLOW\"}");
        assertThat(wrongScope.statusCode()).isEqualTo(422);
        assertThat(type(wrongScope)).endsWith("permission-wrong-scope");

        HttpResponse<String> unknown = call(admin, "PUT",
                "/api/users/access/" + student + "/permissions/users.nothing.read", "{\"effect\":\"ALLOW\"}");
        assertThat(unknown.statusCode()).isEqualTo(422);
        assertThat(type(unknown)).endsWith("unknown-permission");

        HttpResponse<String> badEffect = call(admin, "PUT",
                "/api/users/access/" + student + "/permissions/users.users.read", "{\"effect\":\"MAYBE\"}");
        assertThat(badEffect.statusCode()).isEqualTo(400);
    }

    @Test
    void anotherOrganizationAndAnUnknownAccountLookTheSame() throws Exception {
        UUID otherOrg = organizations.save(Organization.create("x" + UUID.randomUUID().toString().substring(0, 8),
                "Other")).getId();
        UUID foreign = account(otherOrg, Role.STUDENT);

        HttpResponse<String> foreignAccess = call(admin, "GET", "/api/users/access/" + foreign, null);
        HttpResponse<String> unknownAccess = call(admin, "GET", "/api/users/access/" + UUID.randomUUID(), null);

        assertThat(foreignAccess.statusCode()).isEqualTo(404);
        assertThat(unknownAccess.statusCode()).isEqualTo(404);
        assertThat(type(foreignAccess)).isEqualTo(type(unknownAccess));
    }

    @Test
    void accessIncludesSafeAccountSummaryAndPackAndDirectOrigins() throws Exception {
        UUID professor = account(org, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);
        grants.saveAndFlush(UserPermissionGrant.of(professor, "users.users.read",
                UserPermissionGrant.Effect.DENY, null, Instant.now()));

        HttpResponse<String> response = call(admin, "GET", "/api/users/access/" + professor, null);
        JsonNode body = objectMapper.readTree(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.path("account").path("display_name").asText()).isEqualTo("Test Account");
        assertThat(body.path("account").path("email").asText()).startsWith("api-");
        assertThat(body.path("account").path("role").asText()).isEqualTo("PROFESSOR");
        assertThat(body.path("account").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(body.path("sources").path("users.users.read").findValuesAsText("type"))
                .contains("ROLE_PACK", "DIRECT");
        assertThat(body.path("sources").path("users.users.read").findValuesAsText("effect"))
                .contains("DENY");
    }

    @Test
    void accessHidesEmailWithoutTheProfileEquivalentPermission() throws Exception {
        UUID professor = account(org, Role.PROFESSOR);
        UUID reader = account(org, Role.STUDENT);
        grants.saveAndFlush(UserPermissionGrant.of(reader, "users.access.read",
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));

        HttpResponse<String> response = call(reader, "GET", "/api/users/access/" + professor, null);
        JsonNode accountSummary = objectMapper.readTree(response.body()).path("account");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(accountSummary.has("email")).isFalse();
    }

    @Test
    void aPersonWithoutThePermissionCannotReadPacks() throws Exception {
        assertThat(call(student, "GET", "/api/users/packs", null).statusCode()).isEqualTo(403);
    }
}
