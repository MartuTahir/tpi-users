package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationEmailDomainAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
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
import java.util.LinkedHashSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP coverage for organization email-domain policy, impact, and isolation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationEmailDomainsApiIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired OrganizationEmailDomainAuditRepository audit;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initial;
    @Autowired ObjectMapper mapper;

    private Organization organizationA;
    private Organization organizationB;
    private UUID adminA;
    private UUID adminB;
    private UUID insideA;
    private UUID outsideA;
    private String adminBEmail;
    private String outsideEmail;

    @BeforeEach
    void setUp() {
        seeder.seed();
        organizationA = organizations.save(Organization.create(slug(), "Domain A"));
        organizationB = organizations.save(Organization.create(slug(), "Domain B"));
        organizationB.replaceAllowedEmailDomains(new LinkedHashSet<>(java.util.List.of("frc.utn.edu.ar",
                "shared.example")));
        organizations.saveAndFlush(organizationB);
        String run = UUID.randomUUID().toString().substring(0, 8);
        adminA = account(organizationA, Role.ADMIN, "admin-a-" + run + "@frc.utn.edu.ar");
        initial.give(adminA, FactoryPack.ADMIN);
        adminBEmail = "admin-b-" + run + "@frc.utn.edu.ar";
        adminB = account(organizationB, Role.ADMIN, adminBEmail);
        initial.give(adminB, FactoryPack.ORG_ADMIN);
        insideA = account(organizationA, Role.STUDENT, "inside-" + run + "@frc.utn.edu.ar");
        outsideEmail = "outside-" + run + "@gmail.com";
        outsideA = account(organizationA, Role.STUDENT, outsideEmail);
    }

    private String slug() {
        return "m45-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private UUID account(Organization organization, Role role, String email) {
        User user = User.createForOrganization(organization.getId(), "Domain", role.name(), email,
                "$2a$12$h", role, "v1");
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
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void previewsAndUpdatesOnlyTheCallersOrganizationAndAuditsTheChange() throws Exception {
        long beforeAudit = audit.count();
        String request = "{\"domains\":[\"@FRC.UTN.EDU.AR\",\"frc.utn.edu.ar\",\"EXAMPLE.ORG\"]}";

        HttpResponse<String> impact = call(adminA, "POST",
                "/api/users/me/organization/allowed-email-domains/impact", request);
        JsonNode impactBody = mapper.readTree(impact.body());

        assertThat(impact.statusCode()).isEqualTo(200);
        assertThat(impactBody.path("accounts_total").asLong()).isEqualTo(3);
        assertThat(impactBody.path("accounts_outside").asLong()).isEqualTo(1);
        assertThat(impactBody.path("domains_in_use_elsewhere").path("frc.utn.edu.ar").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(impactBody.path("domains_in_use_elsewhere").path("example.org").asLong()).isZero();
        assertThat(impact.body()).doesNotContain("Domain B", adminBEmail);

        HttpResponse<String> updated = call(adminA, "PUT", "/api/users/me/organization/allowed-email-domains",
                request);
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(updated.body()).path("allowed_email_domains").toString())
                .isEqualTo("[\"example.org\",\"frc.utn.edu.ar\"]");
        assertThat(audit.count()).isEqualTo(beforeAudit + 1);

        JsonNode ownA = mapper.readTree(call(adminA, "GET",
                "/api/users/me/organization/allowed-email-domains", null).body());
        JsonNode ownB = mapper.readTree(call(adminB, "GET",
                "/api/users/me/organization/allowed-email-domains", null).body());
        assertThat(ownA.path("allowed_email_domains").toString())
                .isEqualTo("[\"example.org\",\"frc.utn.edu.ar\"]");
        assertThat(ownB.path("allowed_email_domains").toString())
                .isEqualTo("[\"frc.utn.edu.ar\",\"shared.example\"]");

        HttpResponse<String> unrestricted = call(adminA, "PUT",
                "/api/users/me/organization/allowed-email-domains", "{\"domains\":[]}");
        assertThat(unrestricted.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(unrestricted.body()).path("allowed_email_domains").size()).isZero();
        assertThat(audit.count()).isEqualTo(beforeAudit + 2);
        assertThat(users.findById(insideA).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(users.findById(outsideA).orElseThrow().getEmail()).isEqualTo(outsideEmail);
    }

    @Test
    void invalidDomainsAreFieldErrorsAndAccountsWithoutWritePermissionAreDenied() throws Exception {
        HttpResponse<String> invalid = call(adminA, "PUT", "/api/users/me/organization/allowed-email-domains",
                "{\"domains\":[\"*.example.org\"]}");
        JsonNode invalidBody = mapper.readTree(invalid.body());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(invalidBody.path("type").asText()).contains("validation");
        assertThat(invalidBody.path("errors").findValuesAsText("field")).contains("domains[0]");

        for (String path : java.util.List.of("", "/impact")) {
            String method = path.isEmpty() ? "PUT" : "POST";
            HttpResponse<String> denied = call(outsideA, method,
                    "/api/users/me/organization/allowed-email-domains" + path, "{\"domains\":[]}");
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(mapper.readTree(denied.body()).path("type").asText()).contains("access-denied");
        }
    }
}
