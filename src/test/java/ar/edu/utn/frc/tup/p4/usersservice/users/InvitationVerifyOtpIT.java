package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P-C acceptance for the 6-digit code: verify moves the account to
 * PENDING_COURSE and publishes E3 REGISTERED, a wrong code answers the same
 * {@code invalid-code}, and a code from before a resend stops working while
 * the new one does. Both codes are read from the outbox mail, the only
 * mailbox the stack has.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeBackoffice.Config.class)
class InvitationVerifyOtpIT extends AbstractIntegrationTest {

    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String BASE = "/api/users/public/invitations";
    private static final String PASSWORD = "Invitacion2026!";

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @Autowired TermsVersionRepository terms;

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private static String scoped(String token, String code) {
        return "{\"token\":\"" + token + "\",\"code\":\"" + code
                + "\",\"organization_slug\":\"tup\"}";
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String registerNew(String token, String email) throws Exception {
        String body = """
               {"token":"%s","first_names":"Ana","last_names":"Perez","legajo":"%s",
                "password":"%s","terms_version":"%s","organization_slug":"tup"}
               """.formatted(token, "L" + UUID.randomUUID().toString().substring(0, 10), PASSWORD,
                currentTermsVersion());
        assertThat(post(BASE + "/register", body).statusCode()).isEqualTo(200);
        return repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email)).get(0).getId().toString();
    }

    private List<OutboxEvent> otpMails(UUID userId) {
        return outbox.findAll().stream()
                .filter(e -> EmailType.TWO_FACTOR_CODE.eventType().equals(e.getEventType()))
                .filter(e -> userId.equals(e.getAggregateId()))
                .sorted(Comparator.comparing(OutboxEvent::getCreatedAt))
                .toList();
    }

    private String latestCode(UUID userId) {
        try {
            List<OutboxEvent> mails = otpMails(userId);
            return mapper.readTree(mails.get(mails.size() - 1).getPayload())
                    .get("payload").get("variables").get("code").asText();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void the_correct_code_moves_the_account_to_PENDING_COURSE_and_publishes_REGISTERED() throws Exception {
        String email = uniqueEmail("otp-ok");
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        UUID userId = UUID.fromString(registerNew(token, email));
        String code = latestCode(userId);

        HttpResponse<String> response = post(BASE + "/verify-otp",
                scoped(token, code));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).get("status").asText()).isEqualTo("READY_FOR_CODE");
        assertThat(repo.findById(userId).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(tokens.peek(token)).isPresent();
        JsonNode progress = outbox.findAll().stream()
                .filter(e -> "COHORT_INVITATION_PROGRESS".equals(e.getEventType()))
                .map(this::payload)
                .filter(p -> userId.toString().equals(p.path("user_id").asText()))
                .findFirst().orElseThrow();
        assertThat(progress.path("step").asText()).isEqualTo("REGISTERED");
        String legajo = repo.findById(userId).orElseThrow().getLegajo();
        assertThat(legajo).isNotBlank();
        assertThat(progress.path("student_number").asText()).isEqualTo(legajo);
    }

    @Test
    void a_wrong_code_is_400_invalid_code_and_changes_nothing() throws Exception {
        String email = uniqueEmail("otp-wrong");
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        UUID userId = UUID.fromString(registerNew(token, email));

        HttpResponse<String> response = post(BASE + "/verify-otp",
                scoped(token, "000000"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("/errors/invalid-code");
        assertThat(repo.findById(userId).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.PENDING_EMAIL);
    }

    @Test
    void after_a_resend_the_old_code_stops_working_and_the_new_one_works() throws Exception {
        String email = uniqueEmail("otp-resend");
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        UUID userId = UUID.fromString(registerNew(token, email));
        String firstCode = latestCode(userId);

        assertThat(post(BASE + "/resend-otp", "{\"token\":\"" + token + "\",\"organization_slug\":\"tup\"}").statusCode())
                .isEqualTo(200);
        String secondCode = latestCode(userId);
        assertThat(secondCode).isNotEqualTo(firstCode);

        HttpResponse<String> stale = post(BASE + "/verify-otp",
                scoped(token, firstCode));
        assertThat(stale.statusCode()).isEqualTo(400);
        assertThat(stale.body()).contains("/errors/invalid-code");

        HttpResponse<String> fresh = post(BASE + "/verify-otp",
                scoped(token, secondCode));
        assertThat(fresh.statusCode()).isEqualTo(200);
        assertThat(repo.findById(userId).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void resending_for_an_account_that_is_no_longer_pending_email_is_404() throws Exception {
        String email = uniqueEmail("otp-done");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.PENDING_COURSE);
        repo.saveAndFlush(u);
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(),
                InvitationKind.RESUME, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();

        HttpResponse<String> response = post(BASE + "/resend-otp",
                "{\"token\":\"" + token + "\",\"organization_slug\":\"tup\"}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("/errors/invalid-invitation");
    }

    private JsonNode payload(OutboxEvent event) {
        try {
            return mapper.readTree(event.getPayload()).get("payload");
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
