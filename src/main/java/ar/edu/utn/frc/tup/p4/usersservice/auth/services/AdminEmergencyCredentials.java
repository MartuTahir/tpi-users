package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.RecoveryCodes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Installation authority and purpose-separated emergency credential primitives. */
@Component
public final class AdminEmergencyCredentials {

    /** Existing installation-secret verifier. */
    private final PasswordEncoder encoder;
    /** Existing installation recovery-secret hash. */
    private final String secretHash;
    /** Existing secure generation and keyed digest primitives. */
    private final RecoveryCodes crypto;

    /**
     * Uses the installation's existing security material.
     * @param passwordEncoder installation-secret verifier
     * @param configuredSecretHash existing recovery-secret hash
     * @param recoveryCodes existing secure code primitives
     */
    public AdminEmergencyCredentials(PasswordEncoder passwordEncoder,
            @Value("${users.breakglass.secret-hash:}") String configuredSecretHash, RecoveryCodes recoveryCodes) {
        this.encoder = passwordEncoder;
        this.secretHash = configuredSecretHash;
        this.crypto = recoveryCodes;
    }

    /**
     * Checks restricted issuance authority; missing configuration fails closed.
     * @param secret supplied installation secret
     * @return whether the existing installation secret matches
     */
    public boolean authorized(String secret) {
        return !secretHash.isBlank() && secret != null && encoder.matches(secret, secretHash);
    }

    /** @return a once-revealed credential with twenty secure random symbols */
    public String generate() {
        return "EM-" + crypto.generate() + "-" + crypto.generate();
    }

    /**
     * Identifies the isolated login credential namespace.
     * @param code supplied factor
     * @return whether it uses the emergency format
     */
    public boolean accepts(String code) {
        return crypto.normalise(code).matches("EM[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{20}");
    }

    /**
     * Separates emergency credentials from other purposes and owners.
     * @param userId owner
     * @param code supplied credential
     * @return a keyed digest, never plaintext
     */
    public String digest(UUID userId, String code) {
        return crypto.hash("ADMINEMERGENCY:" + userId + ":" + crypto.normalise(code));
    }
}
