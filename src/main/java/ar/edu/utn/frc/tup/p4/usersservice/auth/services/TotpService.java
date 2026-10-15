package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserRecoveryCode;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserRecoveryCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.RecoveryCodes;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The TOTP second factor of a user: enrolling, proving, disabling and the
 * recovery codes. It never logs, returns or stores a secret or a code in
 * clear except where a method says so.
 */
@Service
// Javadoc kept whole: the ordering notes and one @param per argument do not
// fit six lines.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects", "PMD.GodClass"})
public class TotpService {

    /** Recovery codes in a set. */
    public static final int RECOVERY_CODE_COUNT = 10;

    /** Lockout of the login and step-up checks, which need no session. */
    private static final String BUCKET_LOGIN = "totp-login";

    /** Lockout of the signed-in operations on the enrolment. */
    private static final String BUCKET_MANAGE = "totp-manage";

    /** A code from an authenticator app. */
    private static final Pattern SIX_DIGITS = Pattern.compile("\\d{6}");

    /** Enrolments of users. */
    private final UserTotpRepository totps;

    /** Recovery codes of users. */
    private final UserRecoveryCodeRepository recoveryRepo;

    /** Encrypts the secret at rest. */
    private final SecretCipher cipher;

    /** Makes and hashes recovery codes. */
    private final RecoveryCodes recovery;

    /** Issuer and window. */
    private final TotpProperties props;

    /** Lockout counter. */
    private final TokenStore store;

    /** Lockout limits, shared with the login. */
    private final RateLimitProperties rate;

    /** The users side: the account email and the password check. */
    private final CredentialService credentials;

    /** Where "now" comes from. */
    private final Clock clock;

    /**
     * Wires the service.
     *
     * @param userTotpRepository enrolments
     * @param userRecoveryCodeRepository recovery codes
     * @param secretCipher encrypts the secret at rest
     * @param recoveryCodes makes and hashes recovery codes
     * @param totpProperties issuer and window
     * @param tokenStore lockout counter
     * @param rateLimitProperties lockout limits
     * @param credentialService the users side
     * @param systemClock where "now" comes from
     */
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public TotpService(UserTotpRepository userTotpRepository, UserRecoveryCodeRepository userRecoveryCodeRepository,
                       SecretCipher secretCipher, RecoveryCodes recoveryCodes, TotpProperties totpProperties,
                       TokenStore tokenStore, RateLimitProperties rateLimitProperties,
                       CredentialService credentialService, Clock systemClock) {
        this.totps = userTotpRepository;
        this.recoveryRepo = userRecoveryCodeRepository;
        this.cipher = secretCipher;
        this.recovery = recoveryCodes;
        this.props = totpProperties;
        this.store = tokenStore;
        this.rate = rateLimitProperties;
        this.credentials = credentialService;
        this.clock = systemClock;
    }

    /**
     * What the setup hands to the client, once.
     *
     * @param secret the secret, Base32 encoded
     * @param otpauthUri the URI an authenticator app reads from a QR
     */
    public record Enrolment(String secret, String otpauthUri) {

        /**
         * Hides the secret, so no log line can print it by accident.
         *
         * @return a text with no field in it
         */
        @Override
        public String toString() {
            return "Enrolment[redacted]";
        }
    }

    /**
     * Where a user stands.
     *
     * @param enabled whether a code is asked for at login
     * @param pending whether a setup is waiting for its first code
     * @param recoveryCodesRemaining how many recovery codes can still be used
     */
    public record Status(boolean enabled, boolean pending, long recoveryCodesRemaining) { }

    /**
     * Whether login asks this user for an app code.
     *
     * @param userId the user
     * @return {@code true} when an active enrolment exists
     */
    @Transactional(readOnly = true)
    public boolean isActive(UUID userId) {
        return totps.existsByUserIdAndStatusAndDisabledAtIsNull(userId, UserTotp.Status.ACTIVE);
    }

    /**
     * Reports where a user stands.
     *
     * @param userId the user
     * @return the status
     */
    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        UserTotp current = totps.findByUserIdAndDisabledAtIsNull(userId).orElse(null);
        boolean enabled = current != null && current.getStatus() == UserTotp.Status.ACTIVE;
        boolean pending = current != null && current.getStatus() == UserTotp.Status.PENDING;
        return new Status(enabled, pending, enabled ? recoveryRepo.countByUserIdAndUsedAtIsNull(userId) : 0);
    }

    /**
     * Issues a secret. The session alone is not enough, it needs the password
     * too: with a stolen session an attacker could enrol their own app and lock
     * the owner out. The secret stays pending until a code proves it, and a
     * repeated setup before that replaces it. This is the only time it leaves
     * the server.
     *
     * @param userId the signed-in user
     * @param password the current password
     * @return the secret and the URI for the QR
     */
    // Two setups of one account can race, on the first insert or on the update
    // of the pending row. The loser gets a domain error, and nothing in those
    // causes is worth keeping.
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public Enrolment setup(UUID userId, String password) {
        UserTotp current = totps.findByUserIdAndDisabledAtIsNull(userId).orElse(null);
        if (current != null && current.getStatus() == UserTotp.Status.ACTIVE) {
            throw ApiException.totpAlreadyActive();
        }
        throttle(userId, BUCKET_MANAGE);
        if (!credentials.verifyPasswordOf(userId, password)) {
            throw ApiException.invalidPassword();
        }
        byte[] secret = TotpGenerator.generateSecret();
        try {
            Instant now = clock.instant();
            SecretCipher.Sealed sealed = cipher.encrypt(userId, secret);
            if (current == null) {
                totps.saveAndFlush(UserTotp.pending(userId, sealed, now));
            } else {
                current.replaceSecret(sealed, now);
                totps.saveAndFlush(current);
            }
            store.clearRateLimit(BUCKET_MANAGE, userId.toString());
            String encoded = TotpGenerator.base32(secret);
            return new Enrolment(encoded, TotpGenerator.otpauthUri(props.issuer(), accountLabel(userId), encoded));
        } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException e) {
            throw ApiException.totpSetupConflict();
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    /**
     * Proves the pending secret with its first code, activates it and returns
     * the recovery codes, in clear, for the only time. It needs no password:
     * only whoever went through {@link #setup} has seen the secret.
     *
     * @param userId the signed-in user
     * @param code the code the app shows
     * @return the new recovery codes
     */
    @Transactional
    public List<String> confirm(UUID userId, String code) {
        UserTotp pending = totps.findByUserIdAndDisabledAtIsNull(userId)
                .filter(t -> t.getStatus() == UserTotp.Status.PENDING)
                .orElseThrow(ApiException::totpSetupRequired);
        throttle(userId, BUCKET_MANAGE);
        acceptAppCode(pending, code);
        pending.activate(clock.instant());
        flushOrConflict(pending);
        List<String> codes = issueRecoveryCodes(userId);
        store.clearRateLimit(BUCKET_MANAGE, userId.toString());
        return codes;
    }

    /**
     * Checks the second factor of a user whose TOTP is active: an app code, or
     * a recovery code when the value is not six digits. Every check that can
     * reject comes before the one that consumes, so a request that fails does
     * not burn a code. Its lockout is the login's, apart from the one of the
     * signed-in operations: whoever only knows the password can fail here, and
     * that must not stop the owner from managing their enrolment.
     *
     * @param userId the user proving the second factor
     * @param code an app code or a recovery code
     */
    @Transactional
    public void verifySecondFactor(UUID userId, String code) {
        UserTotp active = activeOrInvalid(userId);
        throttle(userId, BUCKET_LOGIN);
        acceptAnyCode(active, code);
        store.clearRateLimit(BUCKET_LOGIN, userId.toString());
    }

    /**
     * Turns TOTP off. Needs the password and a second factor, and nothing is
     * deleted: the enrolment is marked disabled and the unused recovery codes
     * are retired. Sessions stay open.
     *
     * @param userId the signed-in user
     * @param password the current password
     * @param code an app code or a recovery code
     */
    @Transactional
    public void disable(UUID userId, String password, String code) {
        UserTotp active = active(userId).orElseThrow(ApiException::totpNotActive);
        throttle(userId, BUCKET_MANAGE);
        // The password is a rejection that costs nothing, so it goes before the
        // code, which is consumed.
        if (!credentials.verifyPasswordOf(userId, password)) {
            throw ApiException.invalidPassword();
        }
        acceptAnyCode(active, code);
        Instant now = clock.instant();
        active.disable(now);
        flushOrConflict(active);
        recoveryRepo.retireUnused(userId, now);
        store.clearRateLimit(BUCKET_MANAGE, userId.toString());
    }

    /**
     * Replaces the recovery codes. Only an app code is accepted here: a
     * recovery code cannot mint more recovery codes.
     *
     * @param userId the signed-in user
     * @param code the code the app shows
     * @return the new recovery codes, in clear, for the only time
     */
    @Transactional
    public List<String> regenerateRecoveryCodes(UUID userId, String code) {
        UserTotp active = active(userId).orElseThrow(ApiException::totpNotActive);
        throttle(userId, BUCKET_MANAGE);
        acceptAppCode(active, code);
        List<String> codes = issueRecoveryCodes(userId);
        store.clearRateLimit(BUCKET_MANAGE, userId.toString());
        return codes;
    }

    private Optional<UserTotp> active(UUID userId) {
        return totps.findByUserIdAndDisabledAtIsNull(userId)
                .filter(t -> t.getStatus() == UserTotp.Status.ACTIVE);
    }

    private UserTotp activeOrInvalid(UUID userId) {
        return active(userId).orElseThrow(ApiException::invalidCode);
    }

    // Written at once, not at commit: a second tab that changed the same row
    // makes the optimistic lock fail here, where it is a conflict the person can
    // retry, and not later as a server error.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private void flushOrConflict(UserTotp totp) {
        try {
            totps.saveAndFlush(totp);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ApiException.totpSetupConflict();
        }
    }

    private void throttle(UUID userId, String bucket) {
        store.checkRateLimit(bucket, userId.toString(), rate.loginWindow(), rate.loginMaxFailures(), true)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    private void acceptAnyCode(UserTotp totp, String code) {
        if (code != null && SIX_DIGITS.matcher(code).matches()) {
            acceptAppCode(totp, code);
        } else {
            acceptRecoveryCode(totp.getUserId(), code);
        }
    }

    // Accepts a code from the app if it falls in the window and its step is
    // newer than the last one accepted. The step update is one statement, so
    // of two requests with the same code exactly one gets through.
    private void acceptAppCode(UserTotp totp, String code) {
        byte[] secret = cipher.decrypt(totp.getUserId(), totp.sealed());
        OptionalLong step;
        try {
            step = TotpGenerator.match(secret, code, clock.instant(), props.windowSteps());
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
        if (step.isEmpty() || totps.advanceLastUsedStep(totp.getId(), step.getAsLong()) != 1) {
            throw ApiException.invalidCode();
        }
    }

    private void acceptRecoveryCode(UUID userId, String code) {
        if (!recovery.looksLikeCode(code)
                || recoveryRepo.consume(userId, recovery.hash(code), clock.instant()) != 1) {
            throw ApiException.invalidCode();
        }
    }

    private List<String> issueRecoveryCodes(UUID userId) {
        Instant now = clock.instant();
        recoveryRepo.retireUnused(userId, now);
        List<String> codes = new ArrayList<>(RECOVERY_CODE_COUNT);
        List<UserRecoveryCode> rows = new ArrayList<>(RECOVERY_CODE_COUNT);
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            String code = recovery.generate();
            codes.add(code);
            rows.add(UserRecoveryCode.create(userId, recovery.hash(code), now));
        }
        recoveryRepo.saveAll(rows);
        return codes;
    }

    private String accountLabel(UUID userId) {
        String email = credentials.backupMailbox(userId).accountEmail();
        return email == null ? userId.toString() : email;
    }
}
