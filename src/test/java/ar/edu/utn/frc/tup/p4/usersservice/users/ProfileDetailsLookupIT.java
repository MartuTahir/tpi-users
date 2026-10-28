package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PublicRefCodec;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GET /profile/{id}/details gives every allowed role the optional profile data, and scopes the
 * rest by role: the e-mail to ADMIN, or to GESTOR when the person made it visible, and the access
 * dates to ADMIN only. A STUDENT is refused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProfileDetailsLookupIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired UserRepository repo;
    @Autowired UserProfileDetailsRepository detailsRepo;
    @Autowired PublicRefCodec publicRefs;
    @Autowired ObjectMapper objectMapper;

    private UUID admin;
    private UUID gestor;
    private UUID professor;
    private UUID student;
    /** Shows its e-mail to the course. */
    private UUID open;
    /** Hides its e-mail. */
    private UUID hidden;
    /** Never set any extended profile. */
    private UUID blank;
    private String openEmail;

    @BeforeEach
    void seed() {
        admin = persistActive(Role.ADMIN);
        gestor = persistActive(Role.GESTOR);
        professor = persistActive(Role.PROFESSOR);
        student = persistActive(Role.STUDENT);
        open = persistActive(Role.STUDENT);
        hidden = persistActive(Role.STUDENT);
        blank = persistActive(Role.STUDENT);
        openEmail = repo.findById(open).orElseThrow().getEmail();
        persistDetails(open, true);
        persistDetails(hidden, false);
    }

    private UUID persistActive(Role role) {
        User u = User.create("Nombre", "Apellido", "details-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return repo.saveAndFlush(u).getId();
    }

    private void persistDetails(UUID userId, boolean emailVisible) {
        UserProfileDetails row = UserProfileDetails.create(userId);
        row.updateDetails("AR", "Cordoba", "America/Argentina/Cordoba", "hola", emailVisible,
                "UTN FRC", List.of("https://www.linkedin.com/in/alguien"));
        row.recordAccess(Instant.parse("2026-10-04T20:22:00Z"));
        row.recordAccess(Instant.parse("2026-10-09T00:19:00Z"));
        detailsRepo.saveAndFlush(row);
    }

    private HttpResponse<String> get(UUID caller, String role, String idOrRef) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, caller.toString())
                        .header(IdentityHeaders.USER_ROLES, role)
                        .uri(URI.create("http://localhost:" + port + "/api/users/profile/" + idOrRef + "/details"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(UUID caller, String role, UUID target) throws Exception {
        HttpResponse<String> response = get(caller, role, target.toString());
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body());
    }

    @Test
    void every_allowed_role_gets_the_optional_profile_data() throws Exception {
        for (String[] caller : new String[][] {{"ADMIN", admin.toString()}, {"GESTOR", gestor.toString()},
            {"PROFESSOR", professor.toString()}}) {
            JsonNode body = body(UUID.fromString(caller[1]), caller[0], open);

            assertThat(body.get("country").asText()).isEqualTo("AR");
            assertThat(body.get("city").asText()).isEqualTo("Cordoba");
            assertThat(body.get("time_zone").asText()).isEqualTo("America/Argentina/Cordoba");
            assertThat(body.get("workplace").asText()).isEqualTo("UTN FRC");
            assertThat(body.get("description").asText()).isEqualTo("hola");
            assertThat(body.get("social_links")).hasSize(1);
            assertThat(body.get("email_visible_to_course").asBoolean()).isTrue();
        }
    }

    @Test
    void an_ADMIN_sees_the_email_and_the_access_dates_even_when_the_email_is_hidden() throws Exception {
        JsonNode hiddenBody = body(admin, "ADMIN", hidden);

        assertThat(hiddenBody.get("email").asText()).isEqualTo(repo.findById(hidden).orElseThrow().getEmail());
        assertThat(hiddenBody.get("email_visible_to_course").asBoolean()).isFalse();
        assertThat(hiddenBody.get("first_access_at").asText()).isEqualTo("2026-10-04T20:22:00Z");
        assertThat(hiddenBody.get("last_access_at").asText()).isEqualTo("2026-10-09T00:19:00Z");
    }

    @Test
    void a_GESTOR_sees_the_email_only_when_it_is_visible_and_never_the_access_dates() throws Exception {
        JsonNode visible = body(gestor, "GESTOR", open);
        JsonNode concealed = body(gestor, "GESTOR", hidden);

        assertThat(visible.get("email").asText()).isEqualTo(openEmail);
        assertThat(concealed.get("email").isNull()).isTrue();
        assertThat(concealed.get("email_visible_to_course").asBoolean()).isFalse();
        for (JsonNode body : List.of(visible, concealed)) {
            assertThat(body.get("first_access_at").isNull()).isTrue();
            assertThat(body.get("last_access_at").isNull()).isTrue();
        }
    }

    @Test
    void a_PROFESSOR_never_sees_the_email_nor_the_access_dates_but_does_see_the_flag() throws Exception {
        JsonNode body = body(professor, "PROFESSOR", open);

        assertThat(body.get("email").isNull()).isTrue();
        assertThat(body.get("first_access_at").isNull()).isTrue();
        assertThat(body.get("last_access_at").isNull()).isTrue();
        assertThat(body.get("email_visible_to_course").asBoolean()).isTrue();
    }

    @Test
    void an_account_that_never_set_its_profile_answers_defaults_not_an_error() throws Exception {
        JsonNode asProfessor = body(professor, "PROFESSOR", blank);
        JsonNode asAdmin = body(admin, "ADMIN", blank);

        assertThat(asProfessor.get("country").isNull()).isTrue();
        assertThat(asProfessor.get("social_links")).isEmpty();
        assertThat(asProfessor.get("email_visible_to_course").asBoolean()).isFalse();
        assertThat(asAdmin.get("email").asText()).isEqualTo(repo.findById(blank).orElseThrow().getEmail());
        assertThat(asAdmin.get("first_access_at").isNull()).isTrue();
    }

    @Test
    void the_opaque_public_reference_resolves_like_the_id() throws Exception {
        HttpResponse<String> response = get(admin, "ADMIN", publicRefs.encode(open));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(response.body()).get("city").asText()).isEqualTo("Cordoba");
    }

    @Test
    void a_STUDENT_and_an_unknown_account_are_refused() throws Exception {
        assertThat(get(student, "STUDENT", open.toString()).statusCode()).isEqualTo(403);
        assertThat(get(admin, "ADMIN", UUID.randomUUID().toString()).statusCode()).isEqualTo(403);
    }
}
