package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondFactorMethod;

import java.util.UUID;

/**
 * Strategy interface that allows adding TOTP later without changing the
 * login flow.
 */
// Javadoc kept whole: one @param per argument does not fit six lines.
@SuppressWarnings("PMD.CommentSize")
public interface SecondFactorProvider {

    // Generated challenges do NOT return the code: the second factor must
    // exist only in the email and Redis. Tests capture it from the email
    // (TestOtpSpy), not from this contract.

    /**
     * Generates and dispatches the challenge. It does NOT return the code.
     *
     * @param userId id of the user the challenge is for
     * @param email address the challenge is sent to
     * @param firstNames first names used to personalize the email
     */
    void generateChallenge(UUID userId, String email, String firstNames);

    /**
     * Starts the challenge and says how the user will answer it. A provider
     * that picks between several decides once here, so the caller does not have
     * to ask a second time and risk a different answer.
     *
     * @param userId id of the user the challenge is for
     * @param email address the challenge is sent to
     * @param firstNames first names used to personalize the email
     * @return the factor that was started
     */
    default SecondFactorMethod begin(UUID userId, String email, String firstNames) {
        generateChallenge(userId, email, firstNames);
        return SecondFactorMethod.EMAIL;
    }

    /**
     * Verifies a previously generated challenge code.
     *
     * @param userId id of the user the challenge was issued to
     * @param code the code entered by the user
     */
    void verify(UUID userId, String code);
}
