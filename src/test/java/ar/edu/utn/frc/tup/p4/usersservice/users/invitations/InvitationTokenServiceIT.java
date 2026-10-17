package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Redis side of the invitation tokens against a real Redis: round-trip,
 * keep-vs-rotate, the atomic counter and cohort revocation.
 */
class InvitationTokenServiceIT extends AbstractIntegrationTest {

    @Autowired InvitationTokenService tokens;

    private final UUID cohort = UUID.randomUUID();
    private final String email = "invit-" + UUID.randomUUID() + "@utn.edu.ar";

    @Test
    void a_token_round_trips_through_redis_and_is_consumed_only_once() {
        InvitationTokenIssue issue = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);

        assertThat(tokens.peek(issue.secret())).isPresent();
        assertThat(tokens.peek(issue.secret())).isPresent();
        assertThat(tokens.consume(issue.secret())).isPresent();
        assertThat(tokens.peek(issue.secret())).isEmpty();
        assertThat(tokens.consume(issue.secret())).isEmpty();
    }

    @Test
    void resend_false_reuses_the_live_token_and_resend_true_rotates_it() {
        InvitationTokenIssue first = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), false);

        InvitationTokenIssue kept = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), false);
        assertThat(kept.secret()).isNull();
        assertThat(kept.state().expiresAt()).isEqualTo(first.state().expiresAt());

        InvitationTokenIssue rotated = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), true);
        assertThat(rotated.secret()).isNotEqualTo(first.secret());
        assertThat(tokens.peek(first.secret())).isEmpty();
        assertThat(tokens.peek(rotated.secret())).isPresent();
    }

    @Test
    void a_stale_index_never_blocks_a_fresh_link() {
        // Redis TTL is in seconds: the smallest observable expiry is one second.
        InvitationTokenIssue issue = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofMinutes(10), false);

        // The clamp gives it an hour, so consume it as if it had been used and
        // prove the stale index does not block the next issue.
        tokens.consume(issue.secret());
        InvitationTokenIssue fresh = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofMinutes(10), false);

        assertThat(fresh.secret()).isNotNull();
        assertThat(tokens.peek(fresh.secret())).isPresent();
    }

    @Test
    void the_wrong_code_counter_survives_a_rotation() {
        tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);
        tokens.recordCodeAttempt(cohort, email);
        tokens.recordCodeAttempt(cohort, email);

        tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), true);

        // Contract rule 2: a resend rotates the link but never the budget.
        assertThat(tokens.codeAttempts(cohort, email)).isEqualTo(2);
    }

    @Test
    void the_wrong_code_counter_survives_and_resets() {
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
        assertThat(tokens.recordCodeAttempt(cohort, email)).isEqualTo(1);
        assertThat(tokens.recordCodeAttempt(cohort, email)).isEqualTo(2);
        assertThat(tokens.codeAttempts(cohort, email)).isEqualTo(2);

        tokens.clearCodeAttempts(cohort, email);
        assertThat(tokens.codeAttempts(cohort, email)).isZero();
    }

    @Test
    void revoking_by_mail_kills_only_that_link() {
        UUID otherCohort = UUID.randomUUID();
        InvitationTokenIssue first = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);
        InvitationTokenIssue other = tokens.issueOrReuse(otherCohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);

        tokens.revoke(cohort, email);

        assertThat(tokens.peek(first.secret())).isEmpty();
        assertThat(tokens.peek(other.secret())).isPresent();
    }

    @Test
    void revoking_a_cohort_kills_every_link_of_that_cohort() {
        String secondEmail = "invit2-" + UUID.randomUUID() + "@utn.edu.ar";
        InvitationTokenIssue first = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);
        InvitationTokenIssue second = tokens.issueOrReuse(cohort, secondEmail, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false);

        assertThat(tokens.revokeCohort(cohort)).isGreaterThanOrEqualTo(2);

        assertThat(tokens.peek(first.secret())).isEmpty();
        assertThat(tokens.peek(second.secret())).isEmpty();
    }

    @Test
    void the_persisted_cohort_origin_survives_link_revocation_for_a_repeat_audit() {
        UUID sourceOrganizationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        tokens.issueOrReuse(cohort, email, UUID.randomUUID(), InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), false);

        assertThat(tokens.organizationForCohort(cohort)).contains(sourceOrganizationId);

        tokens.revokeCohort(cohort);

        assertThat(tokens.organizationForCohort(cohort)).contains(sourceOrganizationId);
    }

    @Test
    void restore_brings_a_consumed_token_back_while_it_is_still_valid() {
        InvitationTokenIssue issue = tokens.issueOrReuse(cohort, email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), false);
        InvitationTokenState consumed = tokens.consume(issue.secret()).orElseThrow();

        tokens.restore(issue.secret(), consumed);

        assertThat(tokens.peek(issue.secret())).isPresent();
    }
}
