package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondFactorMethod;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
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

        router.begin(user, "ana@utn.edu.ar", "Ana");
        router.verify(user, "123456");

        verify(email).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verify(email).verify(user, "123456");
        verifyNoInteractions(app);
    }

    @Test
    void aUserWithTotpGetsTheAuthenticatorApp() {
        when(totp.isActive(user)).thenReturn(true);

        router.begin(user, "ana@utn.edu.ar", "Ana");
        router.verify(user, "123456");

        verify(app).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verify(app).verify(user, "123456");
        verify(email, never()).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verifyNoInteractions(email);
    }

    @Test
    void everyCallerGetsItsCodeTidiedBeforeItReachesAProvider() {
        when(totp.isActive(user)).thenReturn(false, true, true);

        router.verify(user, "123 456");
        router.verify(user, " 654321" + System.lineSeparator());
        router.verify(user, "abcde - fghij");

        verify(email).verify(user, "123456");
        verify(app).verify(user, "654321");
        verify(app).verify(user, "abcdefghij");
    }

    @Test
    void generateChallengeChoosesLikeBeginSoThereIsNoSecondPlaceThatDecides() {
        when(totp.isActive(user)).thenReturn(false, true);

        router.generateChallenge(user, "ana@gmail.com", "Ana");
        router.generateChallenge(user, "ana@gmail.com", "Ana");

        verify(email).generateChallenge(user, "ana@gmail.com", "Ana");
        verify(app).generateChallenge(user, "ana@gmail.com", "Ana");
        verify(totp, times(2)).isActive(user);
    }

    @Test
    void theChoiceIsMadeForEachCall() {
        when(totp.isActive(user)).thenReturn(false, true);

        router.verify(user, "111111");
        router.verify(user, "222222");

        verify(email).verify(user, "111111");
        verify(app).verify(user, "222222");
    }

    @Test
    void beginStartsTheAppAndSaysSoWithASingleLookup() {
        when(totp.isActive(user)).thenReturn(true);

        SecondFactorMethod method = router.begin(user, "ana@utn.edu.ar", "Ana");

        assertThat(method).isEqualTo(SecondFactorMethod.TOTP);
        verify(app).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verifyNoInteractions(email);
        verify(totp, times(1)).isActive(user);
    }

    @Test
    void beginStartsTheEmailCodeAndSaysSoWithASingleLookup() {
        when(totp.isActive(user)).thenReturn(false);

        SecondFactorMethod method = router.begin(user, "ana@utn.edu.ar", "Ana");

        assertThat(method).isEqualTo(SecondFactorMethod.EMAIL);
        verify(email).generateChallenge(user, "ana@utn.edu.ar", "Ana");
        verifyNoInteractions(app);
        verify(totp, times(1)).isActive(user);
    }

    @Test
    void anEmailUserTypingSomethingThatIsNotSixDigitsNeverReachesTheEmailCode() {
        when(totp.isActive(user)).thenReturn(false);

        for (String typo : new String[] {"ABCDE-FGHIJ", "12345", "1234567", "12345a", "", null}) {
            assertThatThrownBy(() -> router.verify(user, typo)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.getType()).as("for %s", typo).isEqualTo(ErrorTypes.INVALID_CODE));
        }

        verifyNoInteractions(email);
        verifyNoInteractions(app);
    }

    @Test
    void anAppUserMayTypeARecoveryCode() {
        when(totp.isActive(user)).thenReturn(true);

        router.verify(user, "ABCDE-FGHIJ");

        // The router hands the provider the tidied form; the hyphen is not part of the code.
        verify(app).verify(user, "ABCDEFGHIJ");
    }
}
