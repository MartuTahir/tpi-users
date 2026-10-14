package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The {@link SecondFactorProvider} everything else injects. It picks, for each
 * user, the authenticator app when TOTP is active and the e-mail code
 * otherwise. {@code AuthService} and the {@code users/} boundary keep
 * depending on the interface and never learn which one answered.
 */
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
     * Starts the challenge with the user's provider.
     *
     * @param userId the user the challenge is for
     * @param address the address a code is sent to, when one is sent
     * @param firstNames first names used to personalize the e-mail
     */
    @Override
    public void generateChallenge(UUID userId, String address, String firstNames) {
        providerOf(userId).generateChallenge(userId, address, firstNames);
    }

    /**
     * Verifies a code with the user's provider.
     *
     * @param userId the user proving the second factor
     * @param code the code typed by the user
     */
    @Override
    public void verify(UUID userId, String code) {
        providerOf(userId).verify(userId, code);
    }

    private SecondFactorProvider providerOf(UUID userId) {
        return totp.isActive(userId) ? app : email;
    }
}
