package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The monotone delivery ladder shared with Cursos: statuses only move forward,
 * a late result is discarded by its timestamp, and the provider reason is
 * stored truncated so it cannot bloat the token value.
 */
class InvitationDeliveryTransitionsTest {

    private static final Instant T0 = Instant.parse("2026-10-20T12:00:00Z");

    private static InvitationTokenState state(InvitationDeliveryStatus status, Instant updatedAt) {
        return new InvitationTokenState(InvitationTokenState.CURRENT_VERSION, InvitationKind.NEW,
                UUID.randomUUID(), UUID.randomUUID(),
                "ana@utn.edu.ar", "Programacion IV", T0.plusSeconds(604800),
                status, updatedAt, null);
    }

    @Test
    void a_queued_mail_accepts_the_first_result() {
        InvitationTokenState queued = state(InvitationDeliveryStatus.QUEUED, null);

        InvitationTokenState sent = InvitationDeliveryTransitions.apply(queued,
                InvitationDeliveryStatus.SENT, T0, null).orElseThrow();

        assertThat(sent.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
        assertThat(sent.deliveryUpdatedAt()).isEqualTo(T0);
        assertThat(sent.version()).isEqualTo(InvitationTokenState.CURRENT_VERSION);
    }

    @Test
    void the_ladder_never_goes_backwards() {
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.SENT, T0),
                InvitationDeliveryStatus.SENT, T0.plusSeconds(60), null)).isEmpty();
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.FAILED, T0),
                InvitationDeliveryStatus.SENT, T0.plusSeconds(60), null)).isEmpty();
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.BOUNCED, T0),
                InvitationDeliveryStatus.FAILED, T0.plusSeconds(60), null)).isEmpty();
    }

    @Test
    void sent_may_still_fail_or_bounce_and_a_failure_may_still_bounce() {
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.SENT, T0),
                InvitationDeliveryStatus.FAILED, T0.plusSeconds(60), "mailbox full"))
                .map(InvitationTokenState::deliveryStatus)
                .contains(InvitationDeliveryStatus.FAILED);
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.SENT, T0),
                InvitationDeliveryStatus.BOUNCED, T0.plusSeconds(60), null))
                .map(InvitationTokenState::deliveryStatus)
                .contains(InvitationDeliveryStatus.BOUNCED);
        assertThat(InvitationDeliveryTransitions.apply(state(InvitationDeliveryStatus.FAILED, T0),
                InvitationDeliveryStatus.BOUNCED, T0.plusSeconds(60), null))
                .map(InvitationTokenState::deliveryStatus)
                .contains(InvitationDeliveryStatus.BOUNCED);
    }

    @Test
    void a_result_older_than_the_last_applied_one_is_discarded() {
        Optional<InvitationTokenState> stale = InvitationDeliveryTransitions.apply(
                state(InvitationDeliveryStatus.SENT, T0), InvitationDeliveryStatus.FAILED,
                T0.minusSeconds(1), "stale");

        assertThat(stale).isEmpty();
    }

    @Test
    void the_reason_is_truncated_to_the_provider_field_limit() {
        String longReason = "x".repeat(500);

        InvitationTokenState bounced = InvitationDeliveryTransitions.apply(
                state(InvitationDeliveryStatus.SENT, T0), InvitationDeliveryStatus.BOUNCED,
                T0.plusSeconds(1), longReason).orElseThrow();

        assertThat(bounced.deliveryReason()).hasSize(200);
    }

    @Test
    void an_upgrade_from_version_one_rewrites_the_current_version() {
        InvitationTokenState legacy = new InvitationTokenState(1, InvitationKind.NEW,
                UUID.randomUUID(), UUID.randomUUID(),
                "ana@utn.edu.ar", "Programacion IV", T0.plusSeconds(604800));

        InvitationTokenState sent = InvitationDeliveryTransitions.apply(legacy,
                InvitationDeliveryStatus.SENT, T0, null).orElseThrow();

        assertThat(legacy.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.QUEUED);
        assertThat(sent.version()).isEqualTo(2);
        assertThat(sent.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
    }
}
