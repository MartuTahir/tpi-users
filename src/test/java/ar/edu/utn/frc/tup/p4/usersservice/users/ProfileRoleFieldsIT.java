package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GET /profile/{id} is the full profile: only a holder of {@code users.full-profile.read} reads it,
 * and of the factory packs only ADMIN has it. That caller gets {@code email}, {@code legajo} and
 * {@code accountStatus}, what the user directory already exposes. PROFESSOR and GESTOR are denied.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProfileRoleFieldsIT extends AbstractIntegrationTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    @LocalServerPort int port;
    @Autowired UserRepository repo;
    @Autowired ObjectMapper objectMapper;

    private UUID target;
    private String targetLegajo;
    private UUID admin;
    private UUID professor;
    private UUID gestor;

    @BeforeEach
    void seedUsers() {
        target = persistActive("Ana", "Perez", Role.STUDENT);
        targetLegajo = repo.findById(target).orElseThrow().getLegajo();
        admin = persistActive("Beto", "Quiroga", Role.ADMIN);
        professor = persistActive("Cami", "Diaz", Role.PROFESSOR);
        gestor = persistActive("Dani", "Lopez", Role.GESTOR);
    }

    private UUID persistActive(String firstNames, String lastNames, Role role) {
        User u = User.createForOrganization(ORGANIZATION_ID, firstNames, lastNames, "role-fields-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        // The test database is shared and never cleaned: a fixed legajo would
        // make the second seeded account collide (DEC-50, active rows only).
        u.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return withPack(repo.saveAndFlush(u)).getId();
    }

    private HttpResponse<String> get(UUID callerId, String role) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, callerId.toString())
                        .header(IdentityHeaders.USER_ROLES, role)
                        .header(IdentityHeaders.ORGANIZATION_ID, ORGANIZATION_ID.toString())
                        .uri(URI.create("http://localhost:" + port + "/api/users/profile/" + target))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode profileAs(UUID callerId, String role) throws IOException, InterruptedException {
        HttpResponse<String> response = get(callerId, role);

        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body());
    }

    @Test
    void an_ADMIN_caller_sees_email_legajo_and_account_status() throws Exception {
        JsonNode body = profileAs(admin, "ADMIN");

        assertThat(body.get("email").asText()).isNotBlank();
        assertThat(body.get("legajo").asText()).isEqualTo(targetLegajo);
        assertThat(body.get("account_status").asText()).isEqualTo("ACTIVE");
    }

    /**
     * The full profile needs {@code users.full-profile.read}, which the PROFESSOR pack does not hold. A
     * PROFESSOR reads the students of a cohort they teach through {@code GET /profile/{id}/cohorts/{cohortId}}.
     */
    @Test
    void a_PROFESSOR_caller_is_denied_and_learns_nothing_about_the_account() throws Exception {
        assertDenied(get(professor, "PROFESSOR"));
    }

    @Test
    void a_GESTOR_caller_is_denied_and_learns_nothing_about_the_account() throws Exception {
        assertDenied(get(gestor, "GESTOR"));
    }

    private void assertDenied(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied")
                .doesNotContain(targetLegajo, repo.findById(target).orElseThrow().getEmail());
    }
}
