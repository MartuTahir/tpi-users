package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** The sign-up acceptance reaches the person's own terms log (DEC-T13). */
class TermsAcceptanceRecorderTest {

    private final TermsAcceptanceRepository acceptances = mock(TermsAcceptanceRepository.class);
    private final TermsAcceptanceRecorder recorder = new TermsAcceptanceRecorder(acceptances);

    @Test
    void logs_the_version_the_account_signed_up_with() {
        User user = User.create("Ana", "Perez", "ana@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");

        recorder.recordSignUp(user);

        ArgumentCaptor<TermsAcceptance> saved = ArgumentCaptor.forClass(TermsAcceptance.class);
        verify(acceptances).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(user.getId());
        assertThat(saved.getValue().getVersionCode()).isEqualTo("v1.0.3");
        assertThat(saved.getValue().getEventType()).isEqualTo(TermsAcceptanceEventType.ACCEPTED);
    }

    @Test
    void logs_it_at_the_instant_the_account_recorded_it() {
        User user = User.create("Ana", "Perez", "ana@frc.utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");

        recorder.recordSignUp(user);

        ArgumentCaptor<TermsAcceptance> saved = ArgumentCaptor.forClass(TermsAcceptance.class);
        verify(acceptances).save(saved.capture());
        assertThat(saved.getValue().getOccurredAt()).isEqualTo(user.getTermsAcceptedAt());
    }

    @Test
    void logs_nothing_for_an_account_that_accepted_nothing() {
        User admin = User.createAdmin("Root", "Admin", "root@frc.utn.edu.ar", "hash", null);

        recorder.recordSignUp(admin);

        verify(acceptances, never()).save(any());
    }
}
