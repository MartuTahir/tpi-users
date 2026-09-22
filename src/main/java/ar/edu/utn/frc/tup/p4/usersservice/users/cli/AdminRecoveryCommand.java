package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Provides the audited RF-ROL-04 command for recovering administrator access.
 * It intentionally has no HTTP endpoint and is reserved for installations
 * left without an active administrator.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class AdminRecoveryCommand {

    /** Security audit logger for break-glass use. */
    private static final Logger LOG = LoggerFactory.getLogger(AdminRecoveryCommand.class);

    /** Persists the recovered administrator account. */
    private final UserRepository repo;
    /** Verifies the installation secret and hashes the new password. */
    private final PasswordEncoder encoder;
    /** Configured hash of the installation recovery secret. */
    private final String secretHash;
    /** Legal terms version accepted by the recovered account. */
    private final String currentTermsVersion;

    /**
     * Creates the recovery command from its persistence and security dependencies.
     *
     * @param repoDependency user repository
     * @param passwordEncoder password verifier and encoder
     * @param configuredSecretHash hash of the installation recovery secret
     * @param termsVersion currently accepted legal terms version
     */
    public AdminRecoveryCommand(UserRepository repoDependency, PasswordEncoder passwordEncoder,
                                @Value("${users.breakglass.secret-hash:}") String configuredSecretHash,
                                @Value("${users.legal.terms-version}") String termsVersion) {
        this.repo = repoDependency;
        this.encoder = passwordEncoder;
        this.secretHash = configuredSecretHash;
        this.currentTermsVersion = termsVersion;
    }

    /**
     * Creates and persists an administrator after validating the installation secret.
     * Subclasses overriding this operation must retain secret and password validation,
     * synchronous persistence, and the break-glass audit alert.
     *
     * @param secret installation recovery secret
     * @param firstNames administrator first names
     * @param lastNames administrator last names
     * @param email administrator email address
     * @param password administrator plain-text password
     * @return identifier of the recovered administrator account
     * @throws SecurityException if the installation secret is absent or invalid
     */
    public UUID recover(String secret, String firstNames, String lastNames,
                        String email, String password) {
        // Point 1 of the RF: installation secret, compared against a hash.
        if (secretHash.isBlank() || !encoder.matches(secret, secretHash)) {
            throw new SecurityException("Invalid installation secret.");
        }
        PasswordPolicy.validate(password);

        User admin = User.createAdmin(firstNames, lastNames, email,
                encoder.encode(password), currentTermsVersion);
        UUID id = repo.saveAndFlush(admin).getId();

        alert(id);
        return id;
    }

    /**
     * DEC-32 - log-only alert. The admin IS created regardless.
     *
     * @param adminId identifier of the created administrator
     */
    private void alert(UUID adminId) {
        LOG.error("BREAKGLASS_USED adminCreated={}", adminId);
    }
}
