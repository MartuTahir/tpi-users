package ar.edu.utn.frc.tup.p4.usersservice.support;

import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Stands in for Google in tests: no test ever calls Google. A "credential" is
 * {@code fake:<sub>:<email>}; anything else does not verify.
 *
 * <p>Import {@link Config} on the test class that needs it.
 */
public final class FakeGoogleVerifier implements GoogleIdentityVerifier {

    /** Prefix of a credential this fake accepts. */
    private static final String PREFIX = "fake:";

    /** Parts of a credential: prefix, sub and e-mail. */
    private static final int PARTS = 3;

    /**
     * Builds a credential this fake will accept.
     *
     * @param sub   the Google account id it carries
     * @param email the address it carries
     * @return the credential string
     */
    public static String credential(String sub, String email) {
        return PREFIX + sub + ":" + email;
    }

    @Override
    public GoogleIdentity verify(String credential) {
        if (credential == null || !credential.startsWith(PREFIX)) {
            throw ApiException.invalidGoogleCredential();
        }
        String[] parts = credential.split(":", PARTS);
        if (parts.length < PARTS || parts[1].isBlank() || parts[2].isBlank()) {
            throw ApiException.invalidGoogleCredential();
        }
        return new GoogleIdentity(parts[1], parts[2].trim().toLowerCase(java.util.Locale.ROOT), true);
    }

    /** Replaces the real verifier with this fake. */
    @TestConfiguration
    public static class Config {
        /**
         * @return the fake, primary over the Nimbus verifier
         */
        @Bean
        @Primary
        GoogleIdentityVerifier fakeGoogle() {
            return new FakeGoogleVerifier();
        }
    }
}
