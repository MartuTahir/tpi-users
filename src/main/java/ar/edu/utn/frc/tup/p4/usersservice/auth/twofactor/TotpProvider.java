package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Authenticator-app second factor. There is nothing to send: the code is
 * already on the user's phone. Reached only through
 * {@link SecondFactorRouter}, never injected by other classes.
 */
@Component
public class TotpProvider implements SecondFactorProvider {

    /** Checks the code against the user's enrolment. */
    private final TotpService totp;

    /**
     * Wires the provider to the TOTP service.
     *
     * @param totpService checks codes against the user's enrolment
     */
    public TotpProvider(TotpService totpService) {
        this.totp = totpService;
    }

    /**
     * Does nothing: the app already shows the code.
     *
     * @param userId the user the challenge is for
     * @param email unused, no mail is sent
     * @param firstNames unused, no mail is sent
     */
    @Override
    public void generateChallenge(UUID userId, String email, String firstNames) {
        // Nothing to dispatch. The challenge itself lives in the login flow.
    }

    /**
     * Verifies an app code, or a recovery code when the value is not six digits.
     *
     * @param userId the user proving the second factor
     * @param code the code typed by the user
     */
    @Override
    public void verify(UUID userId, String code) {
        totp.verifySecondFactor(userId, code);
    }
}
