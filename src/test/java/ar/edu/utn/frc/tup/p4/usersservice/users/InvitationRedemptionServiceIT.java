package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService.CourseCheck;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * P-B service-level cases that HTTP cannot stage: a closed account in the
 * middle of the flow, the same e-mail in two cohorts, the DEC-47 restore when
 * the transaction rolls back, and an OTP-pending account keeping its link.
 */
class InvitationRedemptionServiceIT extends AbstractIntegrationTest {

    private static final String CODE = "PROG4-2026";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired InvitationRedemptionService redemption;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @MockitoSpyBean OutboxRepository outbox;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean CourseRosterClient roster;
    @Autowired ObjectMapper mapper;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private User student(String email, AccountStatus status) {
        User u = User.createForOrganization(TUP_ID, "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(status);
        return repo.saveAndFlush(u);
    }

    @Test
    void UNAVAILABLE_keeps_the_token_and_the_attempt_counter() {
        String email = uniqueEmail("svc-unavailable");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.UNAVAILABLE, TUP_ID, null));

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.UNAVAILABLE);
        assertThat(tokens.peek(token)).isPresent();
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
    }

    @Test
    void a_deactivated_account_is_invalid_and_is_never_recreated() {
        String email = uniqueEmail("svc-gone");
        User u = student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        u.deactivate();
        repo.saveAndFlush(u);

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.INVALID_TOKEN);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                redemption.redeem(token, TUP_ID)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getType())
                .isEqualTo(ErrorTypes.INVALID_INVITATION);
        assertThat(repo.findByOrganizationIdAndEmailIn(TUP_ID, List.of(email))).hasSize(1);
        assertThat(repo.findByOrganizationIdAndEmailIn(TUP_ID, List.of(email)).get(0).getAccountStatus())
                .isEqualTo(AccountStatus.DEACTIVATED);
    }

    @Test
    void a_rolled_back_redeem_restores_the_token() {
        String email = uniqueEmail("svc-rollback");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            redemption.redeem(token, TUP_ID);
            throw new IllegalStateException("forced failure after the consume");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(tokens.peek(token)).isPresent();
    }

    @Test
    void a_rolled_back_lock_outbox_write_restores_the_token() throws Exception {
        String email = uniqueEmail("svc-lock-rollback");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        for (int attempt = 0; attempt < 4; attempt++) {
            tokens.recordCodeAttempt(cohort, email);
        }
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.NOT_MEMBER, TUP_ID, null));
        doAnswer(invocation -> {
            OutboxEvent event = invocation.getArgument(0);
            if ("COHORT_INVITATION_PROGRESS".equals(event.getEventType())) {
                throw new IllegalStateException("forced outbox failure");
            }
            return invocation.callRealMethod();
        }).when(outbox).save(any(OutboxEvent.class));

        // The message proves the injected failure fired, not some other IllegalStateException.
        assertThatThrownBy(() -> redemption.verifyCourseCode(token, CODE, TUP_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("forced outbox failure");

        assertThat(tokens.peek(token)).isPresent();
        assertThat(tokens.codeAttempts(cohort, email)).isEqualTo(5);
        assertThat(outbox.findAll()).noneMatch(event -> cohort.equals(event.getAggregateId())
                && "COHORT_INVITATION_PROGRESS".equals(event.getEventType()));
    }

    @Test
    void the_same_email_redeems_two_cohorts_without_duplicating_the_account() {
        String email = uniqueEmail("svc-two-cohorts");
        User u = student(email, AccountStatus.ACTIVE);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String firstToken = tokens.issueOrReuse(new InvitationTokenSpec(first, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        String secondToken = tokens.issueOrReuse(new InvitationTokenSpec(second, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, first));
        TransactionTemplate tx = new TransactionTemplate(transactions);

        UUID firstRedeemed = tx.execute(status -> {
            redemption.redeem(firstToken, TUP_ID);
            return redemption.redeem(secondToken, TUP_ID);
        });

        assertThat(firstRedeemed).isEqualTo(u.getId());
        assertThat(repo.findByOrganizationIdAndEmailIn(TUP_ID, List.of(email))).hasSize(1);
        assertThat(outbox.findAll()).filteredOn(e -> "COHORT_INVITATION_PROGRESS".equals(e.getEventType()))
                .filteredOn(e -> first.equals(e.getAggregateId()) || second.equals(e.getAggregateId()))
                .hasSize(2);
    }

    @Test
    void a_pending_email_account_keeps_the_link_and_is_told_to_finish_the_OTP() {
        String email = uniqueEmail("svc-otp");
        student(email, AccountStatus.PENDING_EMAIL);
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.RESUME,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                redemption.redeem(token, TUP_ID)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getType())
                .isEqualTo(ErrorTypes.PENDING_ACCOUNT);
        assertThat(tokens.peek(token)).isPresent();
    }

    private String tokenFor(UUID cohort, String email) {
        return tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.EXISTING,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
    }

    private List<OutboxEvent> progressFor(UUID cohort) {
        return outbox.findAll().stream()
                .filter(e -> "COHORT_INVITATION_PROGRESS".equals(e.getEventType()))
                .filter(e -> cohort.equals(e.getAggregateId()))
                .toList();
    }

    @Test
    void the_code_of_the_invited_cohort_is_a_member() {
        String email = uniqueEmail("svc-own-cohort");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokenFor(cohort, email);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.MEMBER);
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
    }

    @Test
    void a_code_of_another_cohort_spends_an_attempt_and_keeps_the_link() {
        String email = uniqueEmail("svc-other-cohort");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokenFor(cohort, email);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, UUID.randomUUID()));

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.NOT_MEMBER);

        assertThat(tokens.codeAttempts(cohort, email)).isEqualTo(1);
        assertThat(tokens.peek(token)).isPresent();
        assertThat(repo.findByOrganizationIdAndEmailIn(TUP_ID, List.of(email)).get(0).getAccountStatus())
                .isEqualTo(AccountStatus.ACTIVE);
        assertThat(progressFor(cohort)).isEmpty();
    }

    @Test
    void five_codes_of_another_cohort_lock_the_link() throws Exception {
        String email = uniqueEmail("svc-other-cohort-lock");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokenFor(cohort, email);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, UUID.randomUUID()));

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.NOT_MEMBER);
        }
        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.LOCKED);

        assertThat(tokens.peek(token)).isEmpty();
        List<OutboxEvent> progress = progressFor(cohort);
        assertThat(progress).hasSize(1);
        assertThat(mapper.readTree(progress.get(0).getPayload()).get("payload").get("step").asText())
                .isEqualTo("LOCKED");
    }

    @Test
    void a_member_reply_without_cohort_is_unavailable() {
        String email = uniqueEmail("svc-no-cohort");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokenFor(cohort, email);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, null));

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.UNAVAILABLE);
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
        assertThat(tokens.peek(token)).isPresent();
    }

    @Test
    void a_member_of_another_organization_is_still_an_invalid_token() {
        String email = uniqueEmail("svc-other-org");
        student(email, AccountStatus.ACTIVE);
        UUID cohort = UUID.randomUUID();
        String token = tokenFor(cohort, email);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, UUID.randomUUID(), cohort));

        assertThat(redemption.verifyCourseCode(token, CODE, TUP_ID)).isEqualTo(CourseCheck.INVALID_TOKEN);
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
        assertThat(tokens.peek(token)).isPresent();
    }
}
