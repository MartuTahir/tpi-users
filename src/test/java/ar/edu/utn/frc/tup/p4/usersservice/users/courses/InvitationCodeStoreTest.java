package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InvitationCodeStoreTest {

    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final InvitationCodeStore store = new InvitationCodeStore(
            ephemeral, new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)));

    @Test
    void aMissingCounterReadsAsZero() {
        when(ephemeral.find("invitacion-intentos:platform:a@utn.edu.ar")).thenReturn(Optional.empty());

        assertThat(store.attempts("a@utn.edu.ar")).isZero();
    }

    @Test
    void aNonNumericCounterReadsAsZero() {
        when(ephemeral.find("invitacion-intentos:platform:a@utn.edu.ar")).thenReturn(Optional.of("not-a-number"));

        assertThat(store.attempts("a@utn.edu.ar")).isZero();
    }

    @Test
    void recordAttemptWritesTheNextCount() {
        when(ephemeral.find("invitacion-intentos:platform:a@utn.edu.ar")).thenReturn(Optional.of("2"));

        store.recordAttempt("a@utn.edu.ar");

        verify(ephemeral).save("invitacion-intentos:platform:a@utn.edu.ar", "3", Duration.ofDays(7));
    }

    @Test
    void recordAttemptDoesNotThrowWhenRedisIsDown() {
        when(ephemeral.find(anyString())).thenThrow(new RuntimeException("redis down"));

        assertThatCode(() -> store.recordAttempt("a@utn.edu.ar")).doesNotThrowAnyException();
    }

    @Test
    void aSaveFailureDoesNotEscape() {
        when(ephemeral.find(anyString())).thenReturn(Optional.of("1"));
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(ephemeral).save(anyString(), anyString(), any(Duration.class));

        assertThatCode(() -> store.recordAttempt("a@utn.edu.ar")).doesNotThrowAnyException();
    }
}
