package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Stores, confirms and removes a backup email. The address is not a login id.
 * While a Google account is linked its address is the backup address, so a
 * different one first asks to unlink Google, and Google's own address needs no
 * proof link: Google already proved that mailbox.
 */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.ExcessiveImports", "PMD.TooManyMethods"})
public class SecondaryEmailService {

    /** How long the mailbox-proof link stays valid. Same window as activation. */
    private static final Duration LINK_TTL = Duration.ofHours(24);
    /** Random bytes in a link token. */
    private static final int TOKEN_BYTES = 32;
    /** Source of link tokens. */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Rate-limit bucket. Same window and maximum as activation. */
    private static final String QUOTA = "secondary-activation";

    /** Accounts. */
    private final UserRepository users;
    /** Public organization slugs used by links sent from account flows. */
    private final OrganizationRepository organizations;
    /** Short-lived codes, intents and links. */
    private final EphemeralTokenService tokens;
    /** Outbox mail publisher. */
    private final NotificationEventPublisher mails;
    /** Outbox writer for the Google link events. */
    private final GoogleAccountEvents accountEvents;
    /** Rejects a missing address (and, for the backup, the account's main address). */
    private final SecondaryEmailDomainPolicy policy;
    /** Activation-sized quota. */
    private final RateLimitProperties rate;
    /** Code lifetime. */
    private final OtpProperties otp;
    /** Reads and writes the pending intent. */
    private final ObjectMapper mapper;
    /** Public URL used to build the proof link. */
    private final String frontendUrl;

    /**
     * @param userRepository accounts
     * @param organizationRepository public organization slugs
     * @param tokenService short-lived codes, intents and links
     * @param mailPublisher outbox mail publisher
     * @param googleEvents outbox writer for the Google link events
     * @param domainPolicy rejects a missing address or the account's main address
     * @param rateLimits activation-sized quota
     * @param otpProperties code lifetime
     * @param objectMapper reads and writes the pending intent
     * @param publicFrontendUrl public URL used to build the proof link
     */
    public SecondaryEmailService(UserRepository userRepository, OrganizationRepository organizationRepository,
                                 EphemeralTokenService tokenService,
                                 NotificationEventPublisher mailPublisher, GoogleAccountEvents googleEvents,
                                 SecondaryEmailDomainPolicy domainPolicy,
                                 RateLimitProperties rateLimits, OtpProperties otpProperties,
                                 ObjectMapper objectMapper,
                                 @Value("${users.front-url:https://app.tpi.utn.frc}") String publicFrontendUrl) {
        this.users = userRepository;
        this.organizations = organizationRepository;
        this.tokens = tokenService;
        this.mails = mailPublisher;
        this.accountEvents = googleEvents;
        this.policy = domainPolicy;
        this.rate = rateLimits;
        this.otp = otpProperties;
        this.mapper = objectMapper;
        this.frontendUrl = publicFrontendUrl;
    }

    /**
     * Asks to store a backup address without accepting that Google is unlinked.
     *
     * @param userId the signed-in account
     * @param rawEmail the requested address
     * @return whether nothing changed, the link was resent, or a code is required
     */
    @Transactional
    public SecondaryEmailRequestResponse request(UUID userId, String rawEmail) {
        return request(userId, rawEmail, false);
    }

    /**
     * Asks to store a backup address. The address is not written until the
     * institutional code is confirmed, except when it is already the saved one.
     * While Google is linked, any address other than Google's unlinks it, which
     * has to be accepted first: without it nothing is sent.
     *
     * @param userId the signed-in account
     * @param rawEmail the requested address
     * @param acceptGoogleUnlink whether the person accepts that Google is unlinked
     * @return whether nothing changed, the link was resent, or a code is required
     */
    @Transactional
    public SecondaryEmailRequestResponse request(UUID userId, String rawEmail, boolean acceptGoogleUnlink) {
        String email = normalize(rawEmail);
        User user = load(userId);
        policy.reject(email, user.getEmail());
        if (users.takenBySomeoneElse(user.getOrganizationId(), email, userId)) {
            throw ApiException.secondaryEmailTaken();
        }
        boolean unlinks = unlinksGoogle(user, email);
        if (unlinks && !acceptGoogleUnlink) {
            throw ApiException.googleUnlinkRequired();
        }
        if (email.equals(user.getSecondaryEmail()) && user.isSecondaryEmailVerified()) {
            return new SecondaryEmailRequestResponse(SecondaryEmailRequestResult.UNCHANGED);
        }
        spendQuota(userId);
        if (email.equals(user.getSecondaryEmail())) {
            issueVerification(user, email);
            return new SecondaryEmailRequestResponse(SecondaryEmailRequestResult.VERIFICATION_RESENT);
        }
        String code = tokens.generateOneTimeCode(codeKey(userId), otp.twoFactorTtl());
        tokens.save(intentKey(userId), write(new Intent(email, unlinks)), otp.twoFactorTtl());
        mails.send(EmailType.SECONDARY_EMAIL_CHANGE_CODE, userId, user.getEmail(), Map.of(
                "firstNames", user.getFirstNames(),
                "code", code,
                "correo", email));
        return new SecondaryEmailRequestResponse(SecondaryEmailRequestResult.CODE_REQUIRED);
    }

    /**
     * Confirms the institutional code and stores the address. A missing intent
     * answers invalid-code. A wrong code writes nothing. A mismatched address
     * answers pending-mismatch and does not consume the code. When the request
     * said that Google is unlinked, a correct code unlinks it and the address
     * is stored unverified. Google's own address is stored verified.
     *
     * @param userId the signed-in account
     * @param rawEmail the address that was requested
     * @param code the six-digit code
     */
    @Transactional
    public void confirm(UUID userId, String rawEmail, String code) {
        String email = normalize(rawEmail);
        Intent intent = readIntent(userId);
        if (intent == null) {
            throw ApiException.invalidCode();
        }
        if (!intent.email().equals(email)) {
            throw ApiException.pendingMismatch();
        }
        User user = load(userId);
        policy.reject(email, user.getEmail());
        if (users.takenBySomeoneElse(user.getOrganizationId(), email, userId)) {
            throw ApiException.secondaryEmailTaken();
        }
        boolean unlinks = unlinksGoogle(user, email);
        if (unlinks && !intent.unlinkGoogle()) {
            // Google was linked after the request: the person never accepted this.
            throw ApiException.googleUnlinkRequired();
        }
        tokens.verifyOneTimeCode(codeKey(userId), code);
        OnRollback.run(() -> tokens.save(codeKey(userId), code, otp.twoFactorTtl()));
        String unlinkedSub = user.getGoogleSub();
        String unlinkedEmail = user.getGoogleEmail();
        try {
            if (unlinks) {
                user.unlinkGoogle();
            }
            user.replaceSecondaryEmail(email);
            if (user.isGoogleLinked() && email.equals(user.getGoogleEmail())) {
                user.markSecondaryEmailVerified();
            }
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException conflict) {
            ApiException taken = ApiException.secondaryEmailTaken();
            taken.initCause(conflict);
            throw taken;
        }
        if (unlinks) {
            accountEvents.unlinked(userId, unlinkedSub, unlinkedEmail);
        }
        if (user.isSecondaryEmailVerified()) {
            invalidateProofLink(userId);
        } else {
            issueVerification(user, email);
        }
        String stored = tokens.find(intentKey(userId)).orElse(null);
        OnRollback.run(() -> restoreIntent(userId, stored));
        tokens.consume(intentKey(userId));
    }

    /**
     * Removes the backup address and its proof. Does not send mail, does not
     * reset the failed-attempt counter, and does not touch a linked Google account.
     *
     * @param userId the signed-in account
     */
    @Transactional
    public void remove(UUID userId) {
        User user = load(userId);
        String code = tokens.find(codeKey(userId)).orElse(null);
        String intent = tokens.find(intentKey(userId)).orElse(null);
        String hash = tokens.find(indexKey(userId)).orElse(null);
        tokens.consume(codeKey(userId));
        tokens.consume(intentKey(userId));
        if (hash != null) {
            tokens.consume(verifyKey(hash));
            tokens.consume(indexKey(userId));
        }
        OnRollback.run(() -> restoreRemoved(userId, code, intent, hash));
        user.clearSecondaryEmail();
        users.saveAndFlush(user);
    }

    /**
     * Sends a fresh proof link for an unverified backup address.
     *
     * @param userId the signed-in account
     */
    @Transactional
    public void resend(UUID userId) {
        User user = load(userId);
        if (user.getSecondaryEmail() == null) {
            throw ApiException.secondaryNotFound();
        }
        if (user.isSecondaryEmailVerified()) {
            throw ApiException.secondaryAlreadyVerified();
        }
        spendQuota(userId);
        issueVerification(user, user.getSecondaryEmail());
    }

    /**
     * Reads a proof link without spending it. Opening the page must not confirm.
     *
     * @param token the token from the link
     */
    public void previewLink(String token) {
        if (tokens.find(verifyKey(hash(token))).isEmpty()) {
            throw ApiException.invalidLink();
        }
    }

    /**
     * Marks the backup address verified. An expired, used or unknown token
     * answers {@code invalid-link} and does not mark the address.
     *
     * @param token the token from the link
     */
    @Transactional
    public void confirmLink(String token) {
        String digest = hash(token);
        UUID userId = tokens.consume(verifyKey(digest))
                .map(UUID::fromString)
                .orElseThrow(ApiException::invalidLink);
        OnRollback.run(() -> tokens.save(verifyKey(digest), userId.toString(), LINK_TTL));
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::invalidLink);
        if (user.getSecondaryEmail() == null) {
            throw ApiException.invalidLink();
        }
        user.markSecondaryEmailVerified();
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException conflict) {
            ApiException taken = ApiException.secondaryEmailTaken();
            taken.initCause(conflict);
            throw taken;
        }
    }

    /**
     * Stops a pending proof link from working. Used when the backup address
     * becomes verified by another route (Google), so an old link cannot be used
     * to confirm anything afterwards.
     *
     * @param userId the account whose proof link is invalidated
     */
    @Transactional
    public void invalidateProofLink(UUID userId) {
        String digest = tokens.consume(indexKey(userId)).orElse(null);
        if (digest == null) {
            return;
        }
        tokens.consume(verifyKey(digest));
        OnRollback.run(() -> {
            tokens.save(verifyKey(digest), userId.toString(), LINK_TTL);
            tokens.save(indexKey(userId), digest, LINK_TTL);
        });
    }

    // Whether saving the address would unlink the Google account.
    private static boolean unlinksGoogle(User user, String email) {
        return user.isGoogleLinked() && !user.isGoogleOnMainEmail() && !email.equals(user.getGoogleEmail());
    }

    private void issueVerification(User user, String email) {
        String previous = tokens.consume(indexKey(user.getId())).orElse(null);
        if (previous != null) {
            tokens.consume(verifyKey(previous));
        }
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String digest = hash(token);
        tokens.save(verifyKey(digest), user.getId().toString(), LINK_TTL);
        tokens.save(indexKey(user.getId()), digest, LINK_TTL);
        OnRollback.run(() -> restoreLink(user.getId(), digest, previous));
        mails.send(EmailType.SECONDARY_EMAIL_VERIFICATION, user.getId(), email, Map.of(
                "firstNames", user.getFirstNames(),
                "enlace", entryUrl(user) + "/secondary-email?token=" + token));
    }

    private String entryUrl(User user) {
        if (user.getOrganizationId() == null) {
            return frontendUrl + "/platform";
        }
        Organization organization = organizations.findById(user.getOrganizationId())
                .orElseThrow(() -> new IllegalStateException("Organization is missing for an account."));
        return frontendUrl + "/o/" + organization.getSlug();
    }

    private void restoreLink(UUID userId, String digest, String previous) {
        tokens.consume(verifyKey(digest));
        if (previous == null) {
            tokens.consume(indexKey(userId));
            return;
        }
        tokens.save(verifyKey(previous), userId.toString(), LINK_TTL);
        tokens.save(indexKey(userId), previous, LINK_TTL);
    }

    private void restoreRemoved(UUID userId, String code, String intent, String hash) {
        if (code != null) {
            tokens.save(codeKey(userId), code, otp.twoFactorTtl());
        }
        if (intent != null) {
            tokens.save(intentKey(userId), intent, otp.twoFactorTtl());
        }
        if (hash != null) {
            tokens.save(verifyKey(hash), userId.toString(), LINK_TTL);
            tokens.save(indexKey(userId), hash, LINK_TTL);
        }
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

    private static String normalize(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw ApiException.required("email is required", "email");
        }
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    private static String codeKey(UUID userId) {
        return "secondary-change:" + userId;
    }

    private static String intentKey(UUID userId) {
        return "secondary-intent:" + userId;
    }

    private static String verifyKey(String digest) {
        return "secondary-verify:" + digest;
    }

    private static String indexKey(UUID userId) {
        return "secondary-verify-user:" + userId;
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * What is waiting for the institutional code. It is not the stored row.
     *
     * @param email         the address that was requested
     * @param unlinkGoogle  whether a correct code also unlinks the Google account
     */
    record Intent(String email, boolean unlinkGoogle) { }
}
