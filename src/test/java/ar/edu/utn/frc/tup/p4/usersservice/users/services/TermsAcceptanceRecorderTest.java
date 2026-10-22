package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** What a person does with their acceptance reaches their own terms log (DEC-T13) and the admins' audit. */
class TermsAcceptanceRecorderTest {

    private static final Instant NOW = Instant.parse("2026-05-01T12:00:00Z");

    private final TermsAcceptanceRepository acceptances = mock(TermsAcceptanceRepository.class);
    private final TermsAuditRecorder audit = mock(TermsAuditRecorder.class);
    private final TermsAcceptanceRecorder recorder =
            new TermsAcceptanceRecorder(acceptances, audit, Clock.fixed(NOW, ZoneOffset.UTC));

    private TermsAcceptance saved() {
        ArgumentCaptor<TermsAcceptance> saved = ArgumentCaptor.forClass(TermsAcceptance.class);
        verify(acceptances).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void logs_the_version_the_account_signed_up_with() {
        User user = User.create("Ana", "Perez", "ana@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");

        recorder.recordSignUp(user);

        assertThat(saved().getUserId()).isEqualTo(user.getId());
        assertThat(saved().getVersionCode()).isEqualTo("v1.0.3");
        assertThat(saved().getEventType()).isEqualTo(TermsAcceptanceEventType.ACCEPTED);
        verify(audit).byUser(TermsAuditAction.ACCEPTED, user.getId(), "v1.0.3", "sign-up");
    }

    @Test
    void logs_it_at_the_instant_the_account_recorded_it() {
        User user = User.create("Ana", "Perez", "ana@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");

        recorder.recordSignUp(user);

        assertThat(saved().getOccurredAt()).isEqualTo(user.getTermsAcceptedAt());
    }

    @Test
    void logs_nothing_for_an_account_that_accepted_nothing() {
        User admin = User.createAdmin("Root", "Admin", "root@frc.utn.edu.ar", "hash", null);

        recorder.recordSignUp(admin);

        verify(acceptances, never()).save(any());
        verify(audit, never()).byUser(any(), any(), any(), any());
    }

    @Test
    void tells_an_early_acceptance_from_one_of_the_version_in_force() {
        UUID user = UUID.randomUUID();

        recorder.accepted(user, "v1.0.4", true);
        recorder.accepted(user, "v1.0.3", false);

        verify(audit).byUser(TermsAuditAction.ACCEPTED_EARLY, user, "v1.0.4", null);
        verify(audit).byUser(TermsAuditAction.ACCEPTED, user, "v1.0.3", null);
    }

    @Test
    void logs_a_withdrawal_in_both_places() {
        UUID user = UUID.randomUUID();

        recorder.revoked(user, "v1.0.3");
        recorder.earlyWithdrawn(user, "v1.0.4");

        verify(audit).byUser(TermsAuditAction.REVOKED, user, "v1.0.3", null);
        verify(audit).byUser(TermsAuditAction.EARLY_ACCEPTANCE_WITHDRAWN, user, "v1.0.4", null);
    }

    @Test
    void tells_each_person_whose_early_acceptance_a_cancelled_launch_voided() {
        User ana = User.create("Ana", "Perez", "ana@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");
        User beto = User.create("Beto", "Gomez", "beto@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");

        recorder.voided(List.of(ana, beto), "v1.0.4");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<TermsAcceptance>> saved = ArgumentCaptor.forClass(Iterable.class);
        verify(acceptances).saveAll(saved.capture());
        assertThat(saved.getValue()).hasSize(2).allSatisfy(row -> {
            assertThat(row.getEventType()).isEqualTo(TermsAcceptanceEventType.CANCELLED);
            assertThat(row.getVersionCode()).isEqualTo("v1.0.4");
            assertThat(row.getOccurredAt()).isEqualTo(NOW);
        });
        verify(audit).recordForUser(eq(TermsAuditAction.EARLY_ACCEPTANCE_VOIDED), eq(ana.getId()), eq("v1.0.4"), any());
        verify(audit).recordForUser(eq(TermsAuditAction.EARLY_ACCEPTANCE_VOIDED), eq(beto.getId()), eq("v1.0.4"), any());
    }

    @Test
    void a_rejection_only_leaves_a_trace_in_the_audit() {
        UUID user = UUID.randomUUID();

        recorder.rejected(user, "v1.0.3");

        verify(acceptances, never()).save(any());
        verify(audit).byUser(TermsAuditAction.REJECTED, user, "v1.0.3", null);
    }
}
