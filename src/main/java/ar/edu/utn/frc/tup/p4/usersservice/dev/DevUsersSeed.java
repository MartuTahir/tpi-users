package ar.edu.utn.frc.tup.p4.usersservice.dev;

import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;

/**
 * Test-only seed of one professor and one student, both ready to log in.
 * Active only with the {@code dev} Spring profile; delete this class (and the
 * whole {@code dev} package) to remove it.
 */
@Component
@Profile("dev")
@SuppressWarnings("PMD.CommentSize")
public class DevUsersSeed implements ApplicationRunner {

    /** Logger for seed outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(DevUsersSeed.class);

    /** Repository used to check for and store the accounts. */
    private final UserRepository repo;

    /** Encoder applied to the configured passwords. */
    private final PasswordEncoder encoder;

    /** Template that wraps each creation in a transaction. */
    private final TransactionTemplate tx;

    /** Seed values for both accounts. */
    private final DevSeedProperties properties;

    /** Terms version the seeded accounts accept. */
    private final String termsVersion;

    /**
     * Creates the seed runner.
     *
     * @param userRepository repository used to check for and store the accounts
     * @param passwordEncoder encoder applied to the configured passwords
     * @param transactionTemplate template that wraps each creation in a transaction
     * @param seedProperties seed values for both accounts
     * @param currentTermsVersion terms version the seeded accounts accept
     */
    public DevUsersSeed(UserRepository userRepository, PasswordEncoder passwordEncoder,
                        TransactionTemplate transactionTemplate, DevSeedProperties seedProperties,
                        @Value("${users.legal.terms-version}") String currentTermsVersion) {
        this.repo = userRepository;
        this.encoder = passwordEncoder;
        this.tx = transactionTemplate;
        this.properties = seedProperties;
        this.termsVersion = currentTermsVersion;
    }

    /**
     * Seeds the professor and the student when they are configured.
     *
     * @param args the application arguments, not used here
     */
    @Override
    public void run(ApplicationArguments args) {
        seed("professor", "Profesor", properties.professorEmail(),
                properties.professorPassword(), null, Role.PROFESSOR);
        seed("student", "Estudiante", properties.studentEmail(),
                properties.studentPassword(), properties.studentLegajo(), Role.STUDENT);
    }

    /**
     * Creates one account if its e-mail is not already active.
     *
     * @param label log label for the account kind
     * @param firstNames account holder's first names
     * @param email account email
     * @param password account password
     * @param legajo student file number, ignored for staff
     * @param role role to grant
     */
    private void seed(String label, String firstNames, String email, String password,
                      String legajo, Role role) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            LOG.info("Dev seed: {} not configured, skipping.", label);
            return;
        }

        String normalized = email.toLowerCase(Locale.ROOT);
        var existing = repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, normalized);
        if (existing.isPresent()) {
            LOG.info("Dev seed: {} {} already exists with status {}, skipping.",
                    label, normalized, existing.get().getAccountStatus());
            return;
        }

        try {
            PasswordPolicy.validate(password);
            tx.executeWithoutResult(status -> create(firstNames, normalized, password, legajo, role));
            LOG.info("Dev seed: {} {} created.", label, normalized);
        } catch (RuntimeException ex) {
            LOG.error("Dev seed: could not create {} {}.", label, normalized, ex);
        }
    }

    /**
     * Persists one account already active and past the onboarding gates.
     *
     * @param firstNames account holder's first names
     * @param email account email
     * @param password account password
     * @param legajo student file number, ignored for staff
     * @param role role to grant
     */
    private void create(String firstNames, String email, String password, String legajo, Role role) {
        String hash = encoder.encode(password);
        User user = User.create(firstNames, "Test", email, hash, role, termsVersion);
        if (role == Role.STUDENT && legajo != null && !legajo.isBlank()) {
            user.setLegajo(legajo);
        }
        user.activate();
        if (role == Role.STUDENT) {
            user.activateAfterCourseValidation();
        }
        user.changePassword(hash);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        repo.saveAndFlush(user);
    }
}
