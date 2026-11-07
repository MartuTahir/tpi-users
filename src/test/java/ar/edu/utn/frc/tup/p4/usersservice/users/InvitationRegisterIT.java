package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.PageRequest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P-C acceptance for {@code register}: the four branches of the matrix (NEW,
 * RESUME PENDING_EMAIL, RESUME PENDING_COURSE, EXISTING), the unique legajo,
 * the institutional domain and the fixed e-mail of the token. The 6-digit
 * code is read back from the outbox mail, which is the only mailbox the stack
 * has.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeBackoffice.Config.class)
class InvitationRegisterIT extends AbstractIntegrationTest {

    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String REGISTER = "/api/users/public/invitations/register";
    private static final String PASSWORD = "Invitacion2026!";

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired TermsAcceptanceRepository acceptances;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private String uniqueLegajo() {
        return "L" + UUID.randomUUID().toString().substring(0, 10);
    }

    private String issue(String email, InvitationKind kind) {
        return tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(), kind,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
    }

    private HttpResponse<String> register(String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + REGISTER))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String body(String token, String legajo, String terms) {
        return """
               {"token":"%s","first_names":"Ana","last_names":"Perez","legajo":"%s",
                "password":"%s","terms_version":"%s","organization_slug":"tup"}
               """.formatted(token, legajo, PASSWORD, terms);
    }

    private List<OutboxEvent> otpMails(UUID userId) {
        return outbox.findAll().stream()
                .filter(e -> EmailType.TWO_FACTOR_CODE.eventType().equals(e.getEventType()))
                .filter(e -> userId.equals(e.getAggregateId()))
                .toList();
    }

    private User byEmail(String email) {
        return repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email)).stream().findFirst().orElseThrow();
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    @Test
    void a_NEW_registration_creates_PENDING_EMAIL_and_mails_a_code() throws Exception {
        String email = uniqueEmail("register-new");
        String legajo = uniqueLegajo();
        String token = issue(email, InvitationKind.NEW);

        HttpResponse<String> response = register(body(token, legajo, "v1.0.0"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).get("status").asText()).isEqualTo("OTP_SENT");
        User created = byEmail(email);
        assertThat(created.getAccountStatus()).isEqualTo(AccountStatus.PENDING_EMAIL);
        assertThat(created.getRole()).isEqualTo(Role.STUDENT);
        assertThat(created.getLegajo()).isEqualTo(legajo);
        assertThat(created.getEmail()).isEqualTo(email);
        List<OutboxEvent> mails = otpMails(created.getId());
        assertThat(mails).hasSize(1);
        JsonNode payload = mapper.readTree(mails.get(0).getPayload()).get("payload");
        assertThat(payload.get("to").asText()).isEqualTo(email);
        assertThat(payload.get("variables").get("code").asText()).matches("\\d{6}");
        assertThat(tokens.peek(token)).isPresent();
    }

    @Test
    void a_NEW_registration_leaves_its_acceptance_in_the_persons_own_terms_log() throws Exception {
        String email = uniqueEmail("register-terms-log");
        String token = issue(email, InvitationKind.NEW);

        register(body(token, uniqueLegajo(), "v1.0.0"));

        User created = byEmail(email);
        List<TermsAcceptance> log = acceptances
                .findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(created.getId(), PageRequest.of(0, 10))
                .getContent();
        assertThat(log).hasSize(1);
        assertThat(log.get(0).getEventType()).isEqualTo(TermsAcceptanceEventType.ACCEPTED);
        assertThat(log.get(0).getVersionCode()).isEqualTo("v1.0.0");
        assertThat(log.get(0).getOccurredAt()).isEqualTo(created.getTermsAcceptedAt());
    }

    @Test
    void registering_twice_with_the_same_token_does_not_create_a_second_row() throws Exception {
        String email = uniqueEmail("register-twice");
        String token = issue(email, InvitationKind.NEW);

        assertThat(register(body(token, uniqueLegajo(), "v1.0.0")).statusCode()).isEqualTo(200);
        assertThat(register(body(token, uniqueLegajo(), "v1.0.0")).statusCode()).isEqualTo(200);

        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).hasSize(1);
        assertThat(byEmail(email).getAccountStatus()).isEqualTo(AccountStatus.PENDING_EMAIL);
    }

    @Test
    void a_PENDING_EMAIL_resume_reuses_the_row_and_updates_the_legajo() throws Exception {
        String email = uniqueEmail("register-resume");
        String oldLegajo = uniqueLegajo();
        String newLegajo = uniqueLegajo();
        User existing = User.createForOrganization(tup().getId(), "Vieja", "Fila", email, "$2a$12$h", Role.STUDENT, "v1");
        existing.setLegajo(oldLegajo);
        repo.saveAndFlush(existing);
        String token = issue(email, InvitationKind.RESUME);

        HttpResponse<String> response = register(body(token, newLegajo, "v1.0.0"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).hasSize(1);
        User resumed = byEmail(email);
        assertThat(resumed.getId()).isEqualTo(existing.getId());
        assertThat(resumed.getLegajo()).isEqualTo(newLegajo);
        assertThat(resumed.getFirstNames()).isEqualTo("Ana");
        assertThat(otpMails(existing.getId())).hasSize(1);
    }

    @Test
    void a_PENDING_COURSE_resume_answers_READY_FOR_CODE_without_writing() throws Exception {
        String email = uniqueEmail("register-course");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.forceStatusForTest(AccountStatus.PENDING_COURSE);
        repo.saveAndFlush(u);
        String token = issue(email, InvitationKind.RESUME);

        HttpResponse<String> response = register(body(token, uniqueLegajo(), "v1"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).get("status").asText()).isEqualTo("READY_FOR_CODE");
        assertThat(otpMails(u.getId())).isEmpty();
    }

    @Test
    void an_ACTIVE_account_answers_READY_FOR_CODE_without_writing() throws Exception {
        String email = uniqueEmail("register-active");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        String token = issue(email, InvitationKind.EXISTING);

        HttpResponse<String> response = register(body(token, uniqueLegajo(), "v1"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).get("status").asText()).isEqualTo("READY_FOR_CODE");
        assertThat(otpMails(u.getId())).isEmpty();
    }

    @Test
    void a_legajo_of_any_other_account_is_409() throws Exception {
        String takenLegajo = uniqueLegajo();
        User other = User.createForOrganization(tup().getId(), "Otra", "Cuenta", uniqueEmail("register-other"),
                "$2a$12$h", Role.STUDENT, "v1");
        other.setLegajo(takenLegajo);
        repo.saveAndFlush(other);
        String email = uniqueEmail("register-legajo");
        String token = issue(email, InvitationKind.NEW);

        HttpResponse<String> response = register(body(token, takenLegajo, "v1.0.0"));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("/errors/duplicate-legajo");
        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).isEmpty();
    }

    @Test
    void a_foreign_domain_is_403_even_with_a_valid_token() throws Exception {
        String email = "not-institutional-" + UUID.randomUUID() + "@gmail.com";
        String token = issue(email, InvitationKind.NEW);

        HttpResponse<String> response = register(body(token, uniqueLegajo(), "v1"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("/errors/email-not-whitelisted");
    }

    @Test
    void wrong_terms_are_400() throws Exception {
        String email = uniqueEmail("register-terms");
        String token = issue(email, InvitationKind.NEW);

        HttpResponse<String> response = register(body(token, uniqueLegajo(), "v0"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("/errors/validation");
    }

    @Test
    void a_deactivated_account_is_the_generic_404_and_is_never_recreated() throws Exception {
        String email = uniqueEmail("register-gone");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        u.deactivate();
        repo.saveAndFlush(u);
        String token = issue(email, InvitationKind.EXISTING);
        long rowsBefore = repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email)).size();

        HttpResponse<String> response = register(body(token, uniqueLegajo(), "v1"));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("/errors/invalid-invitation");
        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).hasSize((int) rowsBefore);
    }
}
