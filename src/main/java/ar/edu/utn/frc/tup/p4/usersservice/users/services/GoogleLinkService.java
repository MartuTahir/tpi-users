package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Links and unlinks a Google account on an existing institutional account.
 * Google never creates an account here. A half-finished link lives only in the
 * short-lived store until the institutional code is correct: nothing is written
 * to the account before that.
 */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveImports", "PMD.CouplingBetweenObjects",
        "PMD.GodClass"})
public class GoogleLinkService {

    /** Rate-limit bucket. Same window and maximum as activation. */
    private static final String QUOTA = "google-link";
    /** Name of the unique key on the Google account id, as MySQL reports it. */
    private static final String SUBJECT_KEY = "uq_users_active_google_sub";

    /** Accounts. */
    private final UserRepository users;
    /** Short-lived codes and intents. */
    private final EphemeralTokenService tokens;
    /** Outbox mail publisher. */
    private final NotificationEventPublisher mails;
    /** Outbox writer for the Google link events. */
    private final GoogleAccountEvents accountEvents;
    /** Checks the Google token. */
    private final GoogleIdentityVerifier verifier;
    /** Rejects institutional addresses. */
    private final SecondaryEmailDomainPolicy policy;
    /** The backup-address flow, for the proof link a Google link makes obsolete. */
    private final SecondaryEmailService secondaryEmail;
    /** Activation-sized quota. */
    private final RateLimitProperties rate;
    /** Code lifetime. */
    private final OtpProperties otp;
    /** Reads and writes the pending intent. */
    private final ObjectMapper mapper;

    /**
     * @param userRepository accounts
     * @param tokenService short-lived codes and intents
     * @param mailPublisher outbox mail publisher
     * @param googleEvents outbox writer for the Google link events
     * @param googleVerifier checks the Google token
     * @param domainPolicy rejects institutional addresses
     * @param secondaryEmailService the backup-address flow
     * @param rateLimits activation-sized quota
     * @param otpProperties code lifetime
     * @param objectMapper reads and writes the pending intent
     */
    public GoogleLinkService(UserRepository userRepository, EphemeralTokenService tokenService,
                             NotificationEventPublisher mailPublisher, GoogleAccountEvents googleEvents,
                             GoogleIdentityVerifier googleVerifier, SecondaryEmailDomainPolicy domainPolicy,
                             SecondaryEmailService secondaryEmailService, RateLimitProperties rateLimits,
                             OtpProperties otpProperties, ObjectMapper objectMapper) {
        this.users = userRepository;
        this.tokens = tokenService;
        this.mails = mailPublisher;
        this.accountEvents = googleEvents;
        this.verifier = googleVerifier;
        this.policy = domainPolicy;
        this.secondaryEmail = secondaryEmailService;
        this.rate = rateLimits;
        this.otp = otpProperties;
        this.mapper = objectMapper;
    }

    /**
     * Asks to link a Google account. The token is verified first, then the
     * rules run in order and the first failure stops the request: nothing is
     * sent and nothing is stored. When they all pass, a code goes to the
     * institutional mailbox only.
     *
     * @param userId the signed-in account
     * @param credential the ID token Google returned to the client
     * @param acceptReplacement whether the person accepts replacing another backup address
     * @return {@code code_required}: the link is not saved until the code is confirmed
     */
    @Transactional
    public GoogleLinkResponse request(UUID userId, String credential, boolean acceptReplacement) {
        GoogleIdentity identity = verifier.verify(credential);
        User user = load(userId);
        if (user.getAccountStatus() == AccountStatus.PENDING_EMAIL) {
            throw ApiException.pendingAccount(user.getAccountStatus());
        }
        if (user.isGoogleLinked()) {
            throw ApiException.googleAlreadyLinked();
        }
        if (users.findByGoogleSubAndDeletedAtIsNull(identity.subject()).isPresent()) {
            throw ApiException.googleSubjectTaken();
        }
        policy.reject(identity.email(), user.getEmail());
        if (takenBySomeoneElse(identity.email(), userId)) {
            throw ApiException.secondaryEmailTaken();
        }
        if (replaces(user, identity.email()) && !acceptReplacement) {
            throw ApiException.replacementRequired();
        }
        spendQuota(userId);
        String code = tokens.generateOneTimeCode(codeKey(userId), otp.twoFactorTtl());
        tokens.save(intentKey(userId),
                write(new Intent(identity.subject(), identity.email(), acceptReplacement)), otp.twoFactorTtl());
        mails.send(EmailType.GOOGLE_LINK_CODE, userId, user.getEmail(), Map.of(
                "firstNames", user.getFirstNames(),
                "code", code,
                "correo", identity.email()));
        return new GoogleLinkResponse(GoogleLinkResult.CODE_REQUIRED);
    }

    /**
     * Confirms the institutional code and links the Google account. A wrong
     * code writes nothing. If another account took the Google account or the
     * address in the meantime, nothing is saved and the code can be used again.
     *
     * @param userId the signed-in account
     * @param code the six-digit code sent to the institutional mailbox
     */
    @Transactional
    public void confirm(UUID userId, String code) {
        Intent intent = readIntent(userId);
        if (intent == null) {
            throw ApiException.invalidCode();
        }
        User user = load(userId);
        recheck(user, intent);
        tokens.verifyOneTimeCode(codeKey(userId), code);
        OnRollback.run(() -> tokens.save(codeKey(userId), code, otp.twoFactorTtl()));
        String replaced = replaces(user, intent.email()) ? user.getSecondaryEmail() : null;
        try {
            user.linkGoogle(intent.sub(), intent.email());
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException conflict) {
            ApiException taken = takenBy(conflict);
            taken.initCause(conflict);
            throw taken;
        }
        accountEvents.linked(userId, intent.sub(), intent.email(), replaced);
        secondaryEmail.invalidateProofLink(userId);
        String stored = tokens.find(intentKey(userId)).orElse(null);
        OnRollback.run(() -> restoreIntent(userId, stored));
        tokens.consume(intentKey(userId));
    }

    /**
     * Unlinks the Google account. Only the way to sign in goes away: the backup
     * address and its proof stay as they were.
     *
     * @param userId the signed-in account
     */
    @Transactional
    public void unlink(UUID userId) {
        User user = load(userId);
        if (!user.isGoogleLinked()) {
            throw ApiException.googleLinkNotFound();
        }
        String sub = user.getGoogleSub();
        String email = user.getGoogleEmail();
        user.unlinkGoogle();
        users.saveAndFlush(user);
        accountEvents.unlinked(userId, sub, email);
    }

    // Runs again what the request checked: the world may have changed since the code was sent.
    private void recheck(User user, Intent intent) {
        if (user.isGoogleLinked()) {
            throw ApiException.googleAlreadyLinked();
        }
        if (users.findByGoogleSubAndDeletedAtIsNull(intent.sub()).isPresent()) {
            throw ApiException.googleSubjectTaken();
        }
        policy.reject(intent.email(), user.getEmail());
        if (takenBySomeoneElse(intent.email(), user.getId())) {
            throw ApiException.secondaryEmailTaken();
        }
        if (replaces(user, intent.email()) && !intent.replacementAccepted()) {
            throw ApiException.replacementRequired();
        }
    }

    // Whether linking the address would release a different backup address.
    private static boolean replaces(User user, String email) {
        return user.getSecondaryEmail() != null && !user.getSecondaryEmail().equals(email);
    }

    private static ApiException takenBy(DataIntegrityViolationException conflict) {
        String reason = conflict.getMostSpecificCause().getMessage();
        return reason != null && reason.contains(SUBJECT_KEY)
                ? ApiException.googleSubjectTaken()
                : ApiException.secondaryEmailTaken();
    }

    private void restoreIntent(UUID userId, String stored) {
        if (stored != null) {
            tokens.save(intentKey(userId), stored, otp.twoFactorTtl());
        }
    }

    private void spendQuota(UUID userId) {
        tokens.checkRateLimit(QUOTA, userId.toString(), rate.activationWindow(), rate.activationMaxRequests())
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    /** True when another active account already uses the address, as its login or its backup. */
    private boolean takenBySomeoneElse(String email, UUID userId) {
        boolean backup = users.findBySecondaryEmailAndDeletedAtIsNull(email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent();
        if (backup) {
            return true;
        }
        return users.findByEmailAndDeletedAtIsNull(email)
                .filter(other -> !other.getId().equals(userId))
                .isPresent();
    }

    private User load(UUID userId) {
        return users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
    }

    private String write(Intent intent) {
        try {
            return mapper.writeValueAsString(intent);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not write the pending intent", failure);
        }
    }

    private Intent readIntent(UUID userId) {
        String stored = tokens.find(intentKey(userId)).orElse(null);
        if (stored == null) {
            return null;
        }
        try {
            return mapper.readValue(stored, Intent.class);
        } catch (JsonProcessingException unreadable) {
            return null;
        }
    }

    private static String codeKey(UUID userId) {
        return "google-link-code:" + userId;
    }

    private static String intentKey(UUID userId) {
        return "google-link-intent:" + userId;
    }

    /**
     * What is waiting for the institutional code. It is not the stored row.
     *
     * @param sub               Google's stable id for the account
     * @param email             the address Google reported
     * @param replacementAccepted whether the person accepted replacing another backup address
     */
    record Intent(String sub, String email, boolean replacementAccepted) { }
}
