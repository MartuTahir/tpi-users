package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The monotone delivery ladder shared with Cursos: statuses only move forward,
 * the provider's clock never decides control flow (only the stored stamp, which
 * never moves back), and the provider reason is stored truncated so it cannot
 * bloat the token value.
 */
class InvitationDeliveryTransitionsTest {

    private static final Instant T0 = Instant.parse("2026-10-20T12:00:00Z");
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static InvitationTokenState state(InvitationDeliveryStatus status, Instant updatedAt) {
        return new InvitationTokenState(InvitationTokenState.CURRENT_VERSION, InvitationKind.NEW,
                UUID.randomUUID(), UUID.randomUUID(),
                "ana@utn.edu.ar", "Programacion IV", T0.plusSeconds(604800),
                status, updatedAt, null, null, TUP_ID);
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
    void a_bounce_with_an_earlier_provider_clock_still_applies_without_rewinding_the_stamp() {
        InvitationTokenState bounced = InvitationDeliveryTransitions.apply(
                state(InvitationDeliveryStatus.SENT, T0), InvitationDeliveryStatus.BOUNCED,
                T0.minusSeconds(30), "relay clock skew").orElseThrow();

        assertThat(bounced.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.BOUNCED);
        assertThat(bounced.deliveryUpdatedAt()).isEqualTo(T0);
    }

    @Test
    void a_late_sent_never_undoes_a_bounce_even_with_a_later_stamp() {
        assertThat(InvitationDeliveryTransitions.apply(
                state(InvitationDeliveryStatus.BOUNCED, T0), InvitationDeliveryStatus.SENT,
                T0.plusSeconds(3600), null)).isEmpty();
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
    void a_state_written_before_the_delivery_fields_keeps_version_one() {
        InvitationTokenState legacy = new InvitationTokenState(1, InvitationKind.NEW,
                UUID.randomUUID(), UUID.randomUUID(),
                "ana@utn.edu.ar", "Programacion IV", T0.plusSeconds(604800), TUP_ID);

        InvitationTokenState sent = InvitationDeliveryTransitions.apply(legacy,
                InvitationDeliveryStatus.SENT, T0, null).orElseThrow();

        assertThat(legacy.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.QUEUED);
        assertThat(sent.version()).isEqualTo(InvitationTokenState.CURRENT_VERSION);
        assertThat(sent.deliveryStatus()).isEqualTo(InvitationDeliveryStatus.SENT);
    }
}
