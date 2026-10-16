package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondFactorMethod;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyTwoFactorRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The {@link SecondFactorProvider} everything else injects. It picks, for each
 * user, the authenticator app when TOTP is active and the e-mail code
 * otherwise. {@code AuthService} and the {@code users/} boundary keep
 * depending on the interface and never learn which one answered.
 */
// Javadoc kept whole: one @param per argument does not fit six lines.
@SuppressWarnings("PMD.CommentSize")
@Component
@Primary
public class SecondFactorRouter implements SecondFactorProvider {

    /** The e-mail code, for users without TOTP. */
    private final EmailOtpProvider email;

    /** The authenticator app, for users with TOTP active. */
    private final TotpProvider app;

    /** Tells whether a user has TOTP active. */
    private final TotpService totp;

    /**
     * Wires the router to both providers.
     *
     * @param emailOtpProvider the e-mail code provider
     * @param totpProvider the authenticator app provider
     * @param totpService tells whether a user has TOTP active
     */
    public SecondFactorRouter(EmailOtpProvider emailOtpProvider, TotpProvider totpProvider,
                              TotpService totpService) {
        this.email = emailOtpProvider;
        this.app = totpProvider;
        this.totp = totpService;
    }

    /**
     * Starts the challenge with the user's provider. {@link #begin} is the one
     * that chooses, so this is not a second place where the choice is made: a
     * caller that sends a code to another mailbox gets an app user's own
     * factor, never a mail that nothing would validate.
     *
     * @param userId the user the challenge is for
     * @param address the address a code is sent to, when one is sent
     * @param firstNames first names used to personalize the e-mail
     */
    @Override
    public void generateChallenge(UUID userId, String address, String firstNames) {
        begin(userId, address, firstNames);
    }

    /**
     * Starts the challenge with the user's provider and says which one it was.
     * The choice is made once, so what the caller is told is what was started.
     *
     * @param userId the user the challenge is for
     * @param address the address a code is sent to, when one is sent
     * @param firstNames first names used to personalize the e-mail
     * @return the factor that was started
     */
    @Override
    public SecondFactorMethod begin(UUID userId, String address, String firstNames) {
        boolean viaApp = totp.isActive(userId);
        (viaApp ? app : email).generateChallenge(userId, address, firstNames);
        return viaApp ? SecondFactorMethod.TOTP : SecondFactorMethod.EMAIL;
    }

    /**
     * Verifies a code with the user's provider. The code is tidied first, for
     * every caller (login, admin deactivation, Git unlink): an admin who pastes
     * {@code 123 456} must not fall into the recovery-code branch and spend an
     * attempt. The e-mail code is six digits, so anything else is refused here
     * without touching it: a recovery-code shaped typo must not spend one of the
     * attempts of the real code.
     *
     * @param userId the user proving the second factor
     * @param code the code typed by the user
     */
    @Override
    public void verify(UUID userId, String code) {
        String tidy = VerifyTwoFactorRequest.tidy(code);
        if (totp.isActive(userId)) {
            app.verify(userId, tidy);
            return;
        }
        if (!TotpGenerator.isSixDigits(tidy)) {
            throw ApiException.invalidCode();
        }
        email.verify(userId, tidy);
    }
}
