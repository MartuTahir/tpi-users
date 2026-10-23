package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle.Bucket;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * The TOTP second factor of a user: enrolling, proving, disabling and the
 * recovery codes. It never logs, returns or stores a secret or a code in
 * clear except where a method says so.
 */
@Service
// Javadoc kept whole: the ordering notes and one @param per argument do not
// fit six lines.
@SuppressWarnings("PMD.CommentSize")
public class TotpService {

    /** Enrolments of users. */
    private final UserTotpRepository totps;

    /** Recovery codes of users. */
    private final RecoveryCodeService recoveryCodes;

    /** Encrypts the secret at rest. */
    private final SecretCipher cipher;

    /** Issuer and window. */
    private final TotpProperties props;

    /** The lockout of the checks. */
    private final TotpThrottle throttle;

    /** The users side: the account email and the password check. */
    private final CredentialService credentials;

    /** Where "now" comes from. */
    private final Clock clock;

    /** Audit evidence of turning the second factor on and off. */
    private final TotpAudit audit;

    /**
     * Wires the service.
     *
     * @param userTotpRepository enrolments
     * @param recoveryCodeService recovery codes
     * @param secretCipher encrypts the secret at rest
     * @param totpProperties issuer and window
     * @param totpThrottle the lockout of the checks
     * @param credentialService the users side
     * @param systemClock where "now" comes from
     * @param totpAudit audit evidence of turning the second factor on and off
     */
    public TotpService(UserTotpRepository userTotpRepository, RecoveryCodeService recoveryCodeService,
                       SecretCipher secretCipher, TotpProperties totpProperties, TotpThrottle totpThrottle,
                       CredentialService credentialService, Clock systemClock, TotpAudit totpAudit) {
        this.totps = userTotpRepository;
        this.recoveryCodes = recoveryCodeService;
        this.cipher = secretCipher;
        this.props = totpProperties;
        this.throttle = totpThrottle;
        this.credentials = credentialService;
        this.clock = systemClock;
        this.audit = totpAudit;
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
        return new Status(enabled, pending, enabled ? recoveryCodes.remaining(userId) : 0);
    }

    /**
     * Issues a secret. The session alone is not enough, it needs the password
     * too: with a stolen session an attacker could enrol their own app and lock
     * the owner out. The secret stays pending until a code proves it, and a
     * repeated setup before that replaces it. This is the only time it leaves
     * the server. A setup counts as an attempt of the signed-in operations and
     * does not clear them: only a confirm, a disable or a regeneration that
     * succeeds does, so repeating the setup cannot reset the count of confirms.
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
        throttle.check(userId, Bucket.MANAGE);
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
        UserTotp pending = withStatus(userId, UserTotp.Status.PENDING).orElseThrow(ApiException::totpSetupRequired);
        throttle.check(userId, Bucket.MANAGE);
        acceptAppCode(pending, code);
        Instant now = clock.instant();
        pending.activate(now);
        flushOrConflict(pending);
        List<String> codes = recoveryCodes.issue(userId);
        audit.enabled(userId, now);
        throttle.clear(userId, Bucket.MANAGE);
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
        rejectReplay(active, code);
        throttle.check(userId, Bucket.LOGIN);
        acceptAnyCode(active, code);
        throttle.clear(userId, Bucket.LOGIN);
        throttle.clear(userId, Bucket.REPLAY);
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
        rejectReplay(active, code);
        throttle.check(userId, Bucket.MANAGE);
        // The password is a rejection that costs nothing, so it goes before the
        // code, which is consumed.
        if (!credentials.verifyPasswordOf(userId, password)) {
            throw ApiException.invalidPassword();
        }
        acceptAnyCode(active, code);
        Instant now = clock.instant();
        active.disable(now);
        flushOrConflict(active);
        recoveryCodes.retireUnused(userId, now);
        audit.disabled(userId, now);
        throttle.clear(userId, Bucket.MANAGE);
        throttle.clear(userId, Bucket.REPLAY);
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
        rejectReplay(active, code);
        throttle.check(userId, Bucket.MANAGE);
        acceptAppCode(active, code);
        List<String> codes = recoveryCodes.issue(userId);
        audit.recoveryCodesRegenerated(userId, clock.instant());
        throttle.clear(userId, Bucket.MANAGE);
        throttle.clear(userId, Bucket.REPLAY);
        return codes;
    }

    private Optional<UserTotp> active(UUID userId) {
        return withStatus(userId, UserTotp.Status.ACTIVE);
    }

    private Optional<UserTotp> withStatus(UUID userId, UserTotp.Status status) {
        return totps.findByUserIdAndDisabledAtIsNull(userId).filter(t -> t.getStatus() == status);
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

    private void acceptAnyCode(UserTotp totp, String code) {
        if (TotpGenerator.isSixDigits(code)) {
            acceptAppCode(totp, code);
        } else {
            recoveryCodes.accept(totp.getUserId(), code);
        }
    }

    // A code of a step that was already used is refused before the lockout counts
    // it. The person who logs in with a code and, a moment later, confirms a
    // step-up with the same one did nothing wrong, and five of those must not
    // lock them out. The answer is the same as for a wrong code, so nothing is
    // told about which codes were used. The update below stays the authority:
    // if two requests race with the same fresh code, the loser fails there.
    // The check decrypts the secret and computes several HMACs, so it passes a
    // budget of its own first: looser than the login's, and a success clears it.
    private void rejectReplay(UserTotp totp, String code) {
        if (!TotpGenerator.isSixDigits(code)) {
            return;
        }
        throttle.check(totp.getUserId(), Bucket.REPLAY);
        byte[] secret = cipher.decrypt(totp.getUserId(), totp.sealed());
        OptionalLong step;
        try {
            step = TotpGenerator.match(secret, code, clock.instant(), props.windowSteps());
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
        if (step.isPresent() && step.getAsLong() <= totp.getLastUsedStep()) {
            throw ApiException.invalidCode();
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

    private String accountLabel(UUID userId) {
        String email = credentials.backupMailbox(userId).accountEmail();
        return email == null ? userId.toString() : email;
    }
}
