package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The router sends each user to the provider that matches their enrolment. */
class SecondFactorRouterTest {

    private final EmailOtpProvider email = mock(EmailOtpProvider.class);
    private final TotpProvider app = mock(TotpProvider.class);
    private final TotpService totp = mock(TotpService.class);
    private final SecondFactorRouter router = new SecondFactorRouter(email, app, totp);
    private final UUID user = UUID.randomUUID();

    @Test
    void aUserWithoutTotpGetsTheEmailCode() {
        when(totp.isActive(user)).thenReturn(false);

        router.generateChallenge(user, "ana@utn.edu.ar", "Ana");
        router.verify(user, "123456");

        verify(email).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verify(email).verify(user, "123456");
        verifyNoInteractions(app);
    }

    @Test
    void aUserWithTotpGetsTheAuthenticatorApp() {
        when(totp.isActive(user)).thenReturn(true);

        router.generateChallenge(user, "ana@utn.edu.ar", "Ana");
        router.verify(user, "123456");

        verify(app).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verify(app).verify(user, "123456");
        verify(email, never()).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verifyNoInteractions(email);
    }

    @Test
    void theChoiceIsMadeForEachCall() {
        when(totp.isActive(user)).thenReturn(false, true);

        router.verify(user, "111111");
        router.verify(user, "222222");

        verify(email).verify(user, "111111");
        verify(app).verify(user, "222222");
    }
}
