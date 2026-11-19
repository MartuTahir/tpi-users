package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP boundary of {@code GET /api/users/admin-contacts} (DEC-57). The database
 * is shared across suites, so assertions look at the seeded ids only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminContactsIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initial;

    private UUID organizationId;

    @BeforeEach
    void organizationWithTheFactoryPacks() {
        seeder.seed();
        organizationId = organizations.saveAndFlush(Organization.create(
                "contacts-" + UUID.randomUUID().toString().substring(0, 8), "Admin contacts")).getId();
    }

    private final ObjectMapper json = new ObjectMapper();

    private UUID persist(String first, String last, Role role, AccountStatus status, boolean deleted) {
        User u = User.createForOrganization(organizationId, first, last,
                "contacts-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.forceStatusForTest(status);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        if (deleted) {
            u.deactivate();
        }
        return repo.saveAndFlush(u).getId();
    }

    private UUID active(Role role) {
        UUID id = persist("First", "Last", role, AccountStatus.ACTIVE, false);
        initial.forRole(id, role);
        return id;
    }

    private HttpResponse<String> person(UUID userId, Role role) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, userId.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                .header(IdentityHeaders.USER_ROLES, role.name()));
    }

    private HttpResponse<String> service() throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.profile.read"));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                request.uri(URI.create("http://localhost:" + port + "/api/users/admin-contacts")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private List<String> ids(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        json.readTree(response.body()).forEach(row -> ids.add(row.get("id").asText()));
        return ids;
    }

    private void assertDenied(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("type").asText()).endsWith("access-denied");
    }

    @Test
    void a_PROFESSOR_gets_the_active_admins() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID admin = active(Role.ADMIN);

        assertThat(ids(person(professor, Role.PROFESSOR))).contains(admin.toString());
    }

    @Test
    void a_GESTOR_gets_the_active_admins() throws Exception {
        UUID gestor = active(Role.GESTOR);
        UUID admin = active(Role.ADMIN);

        assertThat(ids(person(gestor, Role.GESTOR))).contains(admin.toString());
    }

    @Test
    void an_ADMIN_does_not_see_itself() throws Exception {
        UUID caller = active(Role.ADMIN);
        UUID other = active(Role.ADMIN);

        assertThat(ids(person(caller, Role.ADMIN))).contains(other.toString()).doesNotContain(caller.toString());
    }

    @Test
    void a_deactivated_admin_is_not_listed() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID gone = persist("Gone", "Admin", Role.ADMIN, AccountStatus.ACTIVE, true);

        assertThat(ids(person(professor, Role.PROFESSOR))).doesNotContain(gone.toString());
    }

    @Test
    void a_non_active_admin_is_not_listed() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID pending = persist("Pending", "Admin", Role.ADMIN, AccountStatus.PENDING_EMAIL, false);

        assertThat(ids(person(professor, Role.PROFESSOR))).doesNotContain(pending.toString());
    }

    @Test
    void non_admin_accounts_are_never_listed() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID gestor = active(Role.GESTOR);
        UUID student = active(Role.STUDENT);

        assertThat(ids(person(professor, Role.PROFESSOR)))
                .doesNotContain(professor.toString(), gestor.toString(), student.toString());
    }

    @Test
    void rows_carry_only_id_first_names_and_last_names() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID admin = persist("Ana", "Alfa", Role.ADMIN, AccountStatus.ACTIVE, false);

        JsonNode row = null;
        for (JsonNode candidate : json.readTree(person(professor, Role.PROFESSOR).body())) {
            if (candidate.get("id").asText().equals(admin.toString())) {
                row = candidate;
            }
        }

        assertThat(row).isNotNull();
        List<String> fields = new ArrayList<>();
        row.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "first_names", "last_names");
        assertThat(row.get("first_names").asText()).isEqualTo("Ana");
        assertThat(row.get("last_names").asText()).isEqualTo("Alfa");
    }

    @Test
    void rows_are_ordered_by_last_names_then_first_names_then_id() throws Exception {
        UUID professor = active(Role.PROFESSOR);
        UUID bea = persist("Bea", "Zeta", Role.ADMIN, AccountStatus.ACTIVE, false);
        UUID ana = persist("Ana", "Alfa", Role.ADMIN, AccountStatus.ACTIVE, false);
        UUID carla = persist("Carla", "Alfa", Role.ADMIN, AccountStatus.ACTIVE, false);
        UUID dan1 = persist("Dan", "Alfa", Role.ADMIN, AccountStatus.ACTIVE, false);
        UUID dan2 = persist("Dan", "Alfa", Role.ADMIN, AccountStatus.ACTIVE, false);
        List<String> seeded = List.of(bea, ana, carla, dan1, dan2).stream().map(UUID::toString).toList();
        List<String> twins = List.of(dan1.toString(), dan2.toString()).stream().sorted().toList();

        List<String> ordered = ids(person(professor, Role.PROFESSOR)).stream().filter(seeded::contains).toList();

        assertThat(ordered).containsExactly(ana.toString(), carla.toString(), twins.get(0), twins.get(1),
                bea.toString());
    }

    @Test
    void a_STUDENT_is_denied_with_problem_json() throws Exception {
        assertDenied(person(active(Role.STUDENT), Role.STUDENT));
    }

    @Test
    void a_service_token_is_denied() throws Exception {
        assertDenied(service());
    }
}
