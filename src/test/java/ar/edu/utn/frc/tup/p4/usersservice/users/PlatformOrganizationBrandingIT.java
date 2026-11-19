package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationBrandingAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationBrandingAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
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

/** Configurable organization branding: creation, validation, edition, audit, isolation and public entry. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformOrganizationBrandingIT extends AbstractIntegrationTest {

    private static final String LOGO = "https://cdn.example.edu/logo.png";

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationBrandingAuditRepository brandingAudit;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void createWithBrandingReturnsItAndThePublicEntryServesIt() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write", "platform.organization.read"));
        String slug = slug();
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations", createBody(slug,
                "\"display_name\":\"Acme Login\",\"logo_url\":\"" + LOGO + "\",\"primary_color\":\"#1A2B3C\""));

        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode body = mapper.readTree(created.body());
        assertThat(body.path("name").asText()).isEqualTo("Org " + slug);
        assertThat(body.path("display_name").asText()).isEqualTo("Acme Login");
        assertThat(body.path("logo_url").asText()).isEqualTo(LOGO);
        assertThat(body.path("primary_color").asText()).isEqualTo("#1A2B3C");

        JsonNode pub = mapper.readTree(call(null, "GET", "/api/users/public/organizations/" + slug, null).body());
        assertThat(pub.path("display_name").asText()).isEqualTo("Acme Login");
        assertThat(pub.path("logo_url").asText()).isEqualTo(LOGO);
        assertThat(pub.path("name").asText()).isEqualTo("Org " + slug);
    }

    @Test
    void createWithoutBrandingFallsBackToTheNameAndNoLogo() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations", createBody(slug, ""));

        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(mapper.readTree(created.body()).path("display_name").asText()).isEqualTo("Org " + slug);
        JsonNode pub = mapper.readTree(call(null, "GET", "/api/users/public/organizations/" + slug, null).body());
        assertThat(pub.path("display_name").asText()).isEqualTo("Org " + slug);
        assertThat(pub.path("logo_url").isNull()).isTrue();
    }

    @Test
    void invalidLogoUrlsAndColorsAreRejectedOnCreateAndEdit() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        for (String bad : List.of("http://cdn.example.edu/a.png", "javascript:alert(1)", "ftp://x.example/a.png",
                "data:image/png;base64,AAAA", "//cdn.example.edu/a.png", "https://", "https://user:pw@evil.example/a",
                "https://cdn.example.edu/a b.png", "https://" + "a".repeat(2050))) {
            HttpResponse<String> response = call(actor, "POST", "/api/users/platform/organizations",
                    createBody(slug(), "\"logo_url\":\"" + bad + "\""));
            assertThat(response.statusCode()).as(bad).isEqualTo(400);
        }
        assertThat(call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug(), "\"primary_color\":\"red; background:url(x)\"")).statusCode()).isEqualTo(400);

        UUID id = createOrganization(actor);
        HttpResponse<String> edit = call(actor, "PUT", "/api/users/platform/organizations/" + id + "/branding",
                "{\"logo_url\":\"javascript:alert(1)\"}");
        assertThat(edit.statusCode()).isEqualTo(400);
        assertThat(organizations.findById(id).orElseThrow().getLogoUrl()).isNull();
    }

    @Test
    void editReplacesBrandingAuditsItAndIsIdempotent() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write", "platform.organization.read"));
        UUID id = createOrganization(actor);
        String path = "/api/users/platform/organizations/" + id + "/branding";
        long before = brandingAudit.count();

        HttpResponse<String> edited = call(actor, "PUT", path,
                "{\"display_name\":\"New Name\",\"logo_url\":\"" + LOGO + "\",\"primary_color\":\"#fff\"}");
        assertThat(edited.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(edited.body());
        assertThat(body.path("display_name").asText()).isEqualTo("New Name");
        assertThat(body.path("logo_url").asText()).isEqualTo(LOGO);
        assertThat(brandingAudit.count()).isEqualTo(before + 1);
        OrganizationBrandingAuditEntry entry = brandingAudit.findAll().stream()
                .filter(row -> row.getOrganizationId().equals(id)).findFirst().orElseThrow();
        assertThat(entry.getActorUserId()).isEqualTo(actor);
        assertThat(entry.getPreviousBranding().logoUrl()).isNull();
        assertThat(entry.getNextBranding().logoUrl()).isEqualTo(LOGO);

        assertThat(call(actor, "PUT", path, "{\"display_name\":\"New Name\",\"logo_url\":\"" + LOGO
                + "\",\"primary_color\":\"#fff\"}").statusCode()).isEqualTo(200);
        assertThat(brandingAudit.count()).isEqualTo(before + 1);

        // display_name and primary_color are a full replacement; an absent logo_url leaves the logo alone.
        HttpResponse<String> cleared = call(actor, "PUT", path, "{}");
        assertThat(cleared.statusCode()).isEqualTo(200);
        JsonNode clearedBody = mapper.readTree(cleared.body());
        assertThat(clearedBody.path("logo_url").asText()).isEqualTo(LOGO);
        assertThat(clearedBody.path("primary_color").isNull()).isTrue();
        assertThat(clearedBody.path("display_name").asText()).isEqualTo(clearedBody.path("name").asText());
        assertThat(brandingAudit.count()).isEqualTo(before + 2);
        JsonNode detail = mapper.readTree(call(actor, "GET", "/api/users/platform/organizations/" + id, null).body());
        assertThat(detail.path("logo_url").asText()).isEqualTo(LOGO);

        // The external logo is removed explicitly, like an uploaded one.
        assertThat(call(actor, "DELETE", path.replace("/branding", "/logo"), null).statusCode()).isEqualTo(204);
        JsonNode removed = mapper.readTree(call(actor, "GET", "/api/users/platform/organizations/" + id, null).body());
        assertThat(removed.path("logo_url").isNull()).isTrue();
        assertThat(brandingAudit.count()).isEqualTo(before + 3);
    }

    @Test
    void editRequiresThePlatformWritePermissionAndIsolatesOrganizations() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer);
        UUID other = createOrganization(writer);
        String body = "{\"display_name\":\"X\",\"logo_url\":\"" + LOGO + "\"}";
        String path = "/api/users/platform/organizations/" + id + "/branding";

        UUID reader = platformAccount(Set.of("platform.organization.read"));
        assertThat(call(reader, "PUT", path, body).statusCode()).isEqualTo(403);
        assertThat(call(null, "PUT", path, body).statusCode()).isIn(401, 403);

        User orgAdmin = account(id, Role.ADMIN);
        initialPacks.give(orgAdmin.getId(), FactoryPack.ORG_ADMIN);
        assertThat(call(orgAdmin.getId(), "PUT", path, body).statusCode()).isEqualTo(403);
        assertThat(organizations.findById(id).orElseThrow().getLogoUrl()).isNull();

        assertThat(call(writer, "PUT", path, body).statusCode()).isEqualTo(200);
        assertThat(organizations.findById(other).orElseThrow().getLogoUrl()).isNull();
        assertThat(call(writer, "PUT", "/api/users/platform/organizations/" + UUID.randomUUID() + "/branding", body)
                .statusCode()).isEqualTo(404);
    }

    private UUID createOrganization(UUID actor) throws Exception {
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug(), ""));
        assertThat(created.statusCode()).isEqualTo(201);
        return UUID.fromString(mapper.readTree(created.body()).path("id").asText());
    }

    private UUID platformAccount(Set<String> permissions) {
        UUID id = account(null, Role.ADMIN).getId();
        for (String permission : permissions) {
            grants.saveAndFlush(UserPermissionGrant.of(id, permission, UserPermissionGrant.Effect.ALLOW, null,
                    Instant.now()));
        }
        return id;
    }

    private User account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                "branding-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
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

    private static String createBody(String slug, String extra) {
        return "{\"slug\":\"" + slug + "\",\"name\":\"Org " + slug + "\",\"initial_admin_email\":\"admin-"
                + UUID.randomUUID() + "@utn.edu.ar\"" + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String slug() {
        return "o" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
