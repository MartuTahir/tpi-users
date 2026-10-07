package ar.edu.utn.frc.tup.p4.usersservice.users.services.impl;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserProfileDetailsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** {@link CredentialService} implementation: password storage and checks. */
@Service
public class CredentialServiceImpl implements CredentialService {

    /** Logs a failed access record, which never aborts the login. */
    private static final Logger LOG = LoggerFactory.getLogger(CredentialServiceImpl.class);

    /** Repository used to look up and persist accounts. */
    private final UserRepository repo;
    /** Encodes and matches password hashes. */
    private final PasswordEncoder encoder;
    /** Verifies passwords in constant time, account-exists or not. */
    private final UniformCostPasswordVerifier passwords;
    /** Records the first/last successful login (HU #4075). */
    private final UserProfileDetailsService profileDetails;
    /** Appends to the user's access history (HU #4068). */
    private final LoginHistoryService loginHistory;

    /**
     * @param userRepository used to look up and persist accounts
     * @param passwordEncoder encodes and matches password hashes
     * @param passwordVerifier verifies passwords in constant time
     * @param userProfileDetailsService records the first/last successful login
     * @param loginHistoryService appends to the access history
     */
    public CredentialServiceImpl(UserRepository userRepository, PasswordEncoder passwordEncoder,
                                 UniformCostPasswordVerifier passwordVerifier,
                                 UserProfileDetailsService userProfileDetailsService,
                                 LoginHistoryService loginHistoryService) {
        this.repo = userRepository;
        this.encoder = passwordEncoder;
        this.passwords = passwordVerifier;
        this.profileDetails = userProfileDetailsService;
        this.loginHistory = loginHistoryService;
    }

    /**
     * Not {@code Optional.filter(...)}: that shape only reaches the BCrypt when
     * the row exists, so an unknown e-mail answers ~100 ms faster than a
     * registered one and the timing tells them apart even though the RESULT
     * does not. See {@link UniformCostPasswordVerifier}.
     */
    @Override
    @Transactional(readOnly = true)
    public VerifiedCredentials verifyCredentials(String email, String plainPassword) {
        User u = repo.findByEmailAndDeletedAtIsNull(email.toLowerCase(Locale.ROOT)).orElse(null);
        // Runs the BCrypt in BOTH branches; null hash means "no account".
        if (!passwords.matches(plainPassword, u == null ? null : u.getPasswordHash())) {
            return null;   // does not tell "does not exist" from "wrong password"
        }
        return new VerifiedCredentials(
                u.getId(), List.of(u.getRole()), u.getAccountStatus(),
                u.mustChangePassword(), u.getEmail(), u.getFirstNames());
    }

    /** Validates the new password ({@link PasswordPolicy}) and persists it. */
    @Override
    @Transactional
    public void updatePassword(UUID userId, String newPlainPassword) {
        PasswordPolicy.validate(newPlainPassword);
        User u = repo.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::invalidCredentials);
        u.changePassword(encoder.encode(newPlainPassword));
        repo.save(u);
    }

    /** True if it matches; false for a wrong password or unknown id alike. */
    @Override
    @Transactional(readOnly = true)
    public boolean verifyPasswordOf(UUID userId, String plainPassword) {
        return repo.findByIdAndDeletedAtIsNull(userId)
                .map(u -> encoder.matches(plainPassword, u.getPasswordHash()))
                .orElse(false);
    }

    /** Row-sourced claims for issuing or refreshing a token (DEC-23). */
    @Override
    @Transactional(readOnly = true)
    public TokenData tokenData(UUID userId) {
        User u = repo.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::invalidCredentials);
        return new TokenData(List.of(u.getRole()), u.getAccountStatus(),
                u.mustChangePassword(), u.isFirstLogin());
    }

    /** Data to start a password reset, or null if the email is unknown. */
    @Override
    @Transactional(readOnly = true)
    public ResetData findForPasswordReset(String email) {
        return repo.findByEmailAndDeletedAtIsNull(email.toLowerCase(Locale.ROOT))
                .map(u -> new ResetData(u.getId(), u.getEmail(), u.getFirstNames()))
                .orElse(null);
    }

    /**
     * Delegates to the extended-profile module (HU #4075). Never throws: the
     * access timestamps are secondary to the login itself, and by now the 2FA
     * challenge is already consumed. A duplicate-key race between two first
     * logins is retried once, where the row now exists and it becomes an update.
     */
    @Override
    public void recordLogin(UUID userId) {
        try {
            profileDetails.recordAccess(userId);
        } catch (DataIntegrityViolationException race) {
            retryRecordLogin(userId);
        } catch (RuntimeException failure) {
            LOG.warn("PROFILE_ACCESS_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    /**
     * HU #4068 - hands the login to the history writer, which queues it. The
     * writer never throws, but this is the last line before tokens are issued,
     * so a surprise here must not fail a login whose challenge is consumed.
     */
    @Override
    public void recordLoginHistory(UUID userId, ClientContext client) {
        try {
            loginHistory.recordAsync(userId, client);
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_HISTORY_NOT_QUEUED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    /**
     * HU #4076 - asks the history service whether this login is from a device
     * or a place the account never used, and lets it publish the event. Like
     * {@link #recordLoginHistory}, best-effort: by now the second factor is
     * already consumed, so a failure here must not fail the login. The outbox
     * row is written inside the caller's transaction.
     */
    @Override
    public void publishNewDeviceLoginIfNew(UUID userId, ClientContext client) {
        try {
            loginHistory.publishNewDeviceLoginIfNew(userId, client);
        } catch (RuntimeException failure) {
            LOG.warn("NEW_DEVICE_LOGIN_NOT_PUBLISHED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    private void retryRecordLogin(UUID userId) {
        try {
            profileDetails.recordAccess(userId);
        } catch (RuntimeException failure) {
            LOG.warn("PROFILE_ACCESS_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }
}
