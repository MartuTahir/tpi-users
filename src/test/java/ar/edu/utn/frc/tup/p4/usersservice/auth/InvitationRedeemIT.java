package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * P-B acceptance for {@code redeem} over HTTP: a matching code issues the
 * session cookies and writes E3 REDEEMED + the session audit + the login
 * notice in one transaction; a used link answers the generic 404 without new
 * effects; an unavailable Courses is retryable and consumes nothing; five
 * wrong codes burn the link and publish LOCKED. Courses is mocked here; the
 * real contract of the client lives in its own tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvitationRedeemIT extends AbstractIntegrationTest {

    private static final String REDEEM = "/api/users/public/invitations/redeem";
    private static final String GOOD_CODE = "PROG4-2026";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @MockitoBean CourseRosterClient roster;
    @Autowired DeviceHistoryStore devices;
    @Autowired TokenStore sessions;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private User activeStudent(String email) {
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(u);
    }

    private HttpResponse<String> redeem(String token, String code) throws Exception {
        String body = "{\"token\":\"" + token + "\",\"invitation_code\":\"" + code
                + "\",\"organization_slug\":\"tup\"}";
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + REDEEM))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private List<OutboxEvent> outboxFor(String eventType, UUID aggregateId) {
        return outbox.findAll().stream()
                .filter(e -> eventType.equals(e.getEventType()))
                .filter(e -> aggregateId.equals(e.getAggregateId()))
                .toList();
    }

    @Test
    void a_matching_code_issues_the_session_cookies_and_the_three_events() throws Exception {
        String email = uniqueEmail("redeem-ok");
        User u = activeStudent(email);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, entry, InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(GOOD_CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));

        HttpResponse<String> response = redeem(token, GOOD_CODE);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Set-Cookie"))
                .hasSize(3)
                .anySatisfy(c -> assertThat(c).startsWith("fu_at="))
                .anySatisfy(c -> assertThat(c).startsWith("fu_rt="))
                .allSatisfy(c -> assertThat(c).contains("HttpOnly", "SameSite=Strict"));
        String cookie = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("fu_did=")).findFirst().orElseThrow();
        assertThat(cookie).contains("Path=/api/;");
        String device = cookie.substring("fu_did=".length(), cookie.indexOf(';'));
        assertThat(devices.devicesOf(u.getId(), Instant.now())).containsOnlyKeys(device);
        assertThat(sessions.findSessions(u.getId())).hasSize(1);
        assertThat(repo.findById(u.getId()).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);

        List<OutboxEvent> progress = outboxFor("COHORT_INVITATION_PROGRESS", cohort);
        assertThat(progress).hasSize(1);
        JsonNode progressPayload = mapper.readTree(progress.get(0).getPayload()).get("payload");
        assertThat(progressPayload.get("step").asText()).isEqualTo("REDEEMED");
        assertThat(progressPayload.get("user_id").asText()).isEqualTo(u.getId().toString());
        // An account with no legajo still publishes the step, with the field as null.
        assertThat(progressPayload.has("student_number")).isTrue();
        assertThat(progressPayload.get("student_number").isNull()).isTrue();
        assertThat(progressPayload.get("roster_entry_id").asText()).isEqualTo(entry.toString());
        assertThat(outboxFor("INVITATION_SESSION_ISSUED", u.getId())).hasSize(1);
        List<OutboxEvent> notices = outboxFor(EmailType.LOGIN_NOTICE.eventType(), u.getId());
        assertThat(notices).hasSize(1);
        assertThat(mapper.readTree(notices.get(0).getPayload()).get("payload").get("to").asText())
                .isEqualTo(email);
        assertThat(tokens.peek(token)).isEmpty();
    }

    @Test
    void a_second_redeem_of_the_same_link_is_404_and_writes_nothing_new() throws Exception {
        String email = uniqueEmail("redeem-replay");
        User u = activeStudent(email);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(GOOD_CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));
        assertThat(redeem(token, GOOD_CODE).statusCode()).isEqualTo(200);
        long effects = outboxFor("COHORT_INVITATION_PROGRESS", cohort).size()
                + outboxFor("INVITATION_SESSION_ISSUED", u.getId()).size()
                + outboxFor(EmailType.LOGIN_NOTICE.eventType(), u.getId()).size();

        HttpResponse<String> replay = redeem(token, GOOD_CODE);

        assertThat(replay.statusCode()).isEqualTo(404);
        assertThat(replay.body()).contains("/errors/invalid-invitation");
        assertThat(outboxFor("COHORT_INVITATION_PROGRESS", cohort).size()
                + outboxFor("INVITATION_SESSION_ISSUED", u.getId()).size()
                + outboxFor(EmailType.LOGIN_NOTICE.eventType(), u.getId()).size())
                .isEqualTo(effects);
        assertThat(effects).isEqualTo(3);
    }

    @Test
    void UNAVAILABLE_is_503_and_consumes_neither_attempts_nor_the_token() throws Exception {
        String email = uniqueEmail("redeem-unavailable");
        activeStudent(email);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(GOOD_CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.UNAVAILABLE, TUP_ID, null));

        HttpResponse<String> response = redeem(token, GOOD_CODE);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("/errors/course-unavailable");
        assertThat(tokens.peek(token)).isPresent();
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
    }

    @Test
    void a_correct_code_still_redeems_when_the_wrong_code_budget_is_spent() throws Exception {
        String email = uniqueEmail("redeem-budget");
        activeStudent(email);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        for (int attempt = 0; attempt < 5; attempt++) {
            tokens.recordCodeAttempt(cohort, email);
        }
        when(roster.checkScoped(GOOD_CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));

        HttpResponse<String> response = redeem(token, GOOD_CODE);

        // The budget only gates wrong codes; the owner of the mailbox still
        // gets in, and the successful redeem clears the counter.
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
    }

    @Test
    void four_wrong_codes_keep_the_link_and_the_fifth_locks_it() throws Exception {
        String email = uniqueEmail("redeem-locked");
        User u = activeStudent(email);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, entry, InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped("WRONG", email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.NOT_MEMBER, TUP_ID, null));

        for (int attempt = 1; attempt <= 4; attempt++) {
            HttpResponse<String> response = redeem(token, "WRONG");
            assertThat(response.statusCode()).as("attempt %s", attempt).isEqualTo(400);
            assertThat(response.body()).contains("/errors/invalid-code");
            assertThat(tokens.peek(token)).isPresent();
        }

        HttpResponse<String> fifth = redeem(token, "WRONG");

        assertThat(fifth.statusCode()).isEqualTo(409);
        assertThat(fifth.body()).contains("/errors/invitation-locked");
        assertThat(tokens.peek(token)).isEmpty();
        List<OutboxEvent> locked = outboxFor("COHORT_INVITATION_PROGRESS", cohort);
        assertThat(locked).hasSize(1);
        JsonNode payload = mapper.readTree(locked.get(0).getPayload()).get("payload");
        assertThat(payload.get("step").asText()).isEqualTo("LOCKED");
        assertThat(payload.get("roster_entry_id").asText()).isEqualTo(entry.toString());
        assertThat(outboxFor("INVITATION_TOKEN_LOCKED", cohort)).hasSize(1);
    }

    @Test
    void a_code_of_another_cohort_is_an_invalid_code_and_enrolls_nothing() throws Exception {
        String email = uniqueEmail("redeem-cross-cohort");
        User u = activeStudent(email);
        UUID cohortA = UUID.randomUUID();
        UUID cohortB = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohortB, email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped("OTHER-COHORT", email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohortA));
        when(roster.checkScoped(GOOD_CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohortB));

        HttpResponse<String> wrong = redeem(token, "OTHER-COHORT");

        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(wrong.body()).contains("/errors/invalid-code");
        assertThat(wrong.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("fu_at="));
        assertThat(tokens.peek(token)).isPresent();
        assertThat(tokens.codeAttempts(cohortB, email)).isEqualTo(1);
        assertThat(outboxFor("COHORT_INVITATION_PROGRESS", cohortB)).isEmpty();
        assertThat(outboxFor("INVITATION_SESSION_ISSUED", u.getId())).isEmpty();

        HttpResponse<String> right = redeem(token, GOOD_CODE);

        assertThat(right.statusCode()).isEqualTo(200);
        List<OutboxEvent> progress = outboxFor("COHORT_INVITATION_PROGRESS", cohortB);
        assertThat(progress).hasSize(1);
        assertThat(mapper.readTree(progress.get(0).getPayload()).get("payload").get("step").asText())
                .isEqualTo("REDEEMED");
    }
}
