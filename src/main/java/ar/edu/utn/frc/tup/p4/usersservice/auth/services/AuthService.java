package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondFactorMethod;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RotationResult.Retried;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RotationResult.Reused;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RotationResult.Rotated;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RotationResult.Unknown;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmergencyCodeFormat;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.mail.EmailMask;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginAlertPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Login flow of a person: credentials, second factor, token issuance,
 * refresh rotation and logout.
 */
@Service
// The constructor Javadoc needs one @param per dependency, which Checkstyle
// requires and PMD then counts as an oversized comment. Suppressed here, not
// trimmed: dropping the tags would only move the complaint to Checkstyle.
@SuppressWarnings("PMD.CommentSize")
public class AuthService {

    /** Redis key prefix of an open login challenge. The value is the user id. */
    private static final String CHALLENGE_KEY = "desafio:";

    /** Rate-limit bucket for Google sign-ins, keyed on Google's account id. */
    private static final String GOOGLE_LOGIN_BUCKET = "google-login";

    /** Marks a challenge that was opened by a Google sign-in. */
    private static final String CHALLENGE_SOURCE_GOOGLE = "GOOGLE";

    /** The gateway to users/: credential checks and token data. */
    private final CredentialService credentials;

    /** Generates and verifies the second-factor challenge. */
    private final SecondFactorProvider secondFactor;

    /** Signs the access tokens. */
    private final TokenService tokens;

    /** Sessions, refresh tokens, families and rate-limit counters. */
    private final TokenStore store;

    /** Short-lived values: 2FA challenges and rotated refresh markers. */
    private final EphemeralTokenService ephemeralTokens;

    /** Access and refresh token lifetimes. */
    private final JwtProperties jwt;

    /** Lifetimes Backoffice can change. */
    private final DynamicParameters dynamicParameters;

    /** Login and 2FA rate limits. */
    private final RateLimitProperties rate;

    /** Lifetime of the 2FA code, shared with its challenge. */
    private final OtpProperties otpProps;

    /** Resolves the same approximate location used by access history. */
    private final GeoLocator geo;

    /** Checks the token Google handed to the browser. */
    private final GoogleIdentityVerifier googleVerifier;

    /** Remembers which browser each login came from. */
    private final DeviceHistoryService deviceHistory;

    /** Tells whether a user answers the challenge with an authenticator app. */
    private final TotpService totp;
    /** Login-only recovery of an existing administrator's second factor. */
    private final AdminEmergencyRecoveryService emergencyRecovery;
    /** Ordinary verification and post-emergency login completion, without a suspended outer transaction. */
    private final TransactionTemplate verificationTransaction;
    /** DEC-56: trusted devices that skip the second factor; it holds all of that logic. */
    private final TrustedDeviceService trustedDevices;

    /** Audit evidence of an account locked by failed logins. */
    private final LoginLockAudit lockAudit;

    /**
     * Creates the service with its collaborators.
     *
     * @param credentialService the gateway to users/
     * @param secondFactorProvider the second-factor provider
     * @param tokenService the access token signer
     * @param tokenStore the session and refresh token store
     * @param ephemeralTokenService the store for short-lived values
     * @param jwtProperties the token lifetimes
     * @param rateLimitProperties the login and 2FA rate limits
     * @param otpProperties the 2FA code settings
     * @param geoLocator IP-to-place lookup shared with access history
     * @param googleIdentityVerifier checks the token Google handed to the browser
     * @param totpService tells whether a user answers with an authenticator app
     * @param adminEmergencyRecoveryService isolated emergency login factor
     * @param transactionTemplate ordinary login transaction boundary
     * @param deviceHistoryService remembers which browser each login came from
     * @param trustedDeviceService trusted devices that skip the second factor
     * @param loginLockAudit audit evidence of an account locked by failed logins
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public AuthService(CredentialService credentialService, SecondFactorProvider secondFactorProvider,
                       TokenService tokenService, TokenStore tokenStore,
                       EphemeralTokenService ephemeralTokenService,
                       JwtProperties jwtProperties, RateLimitProperties rateLimitProperties,
                       OtpProperties otpProperties, GeoLocator geoLocator,
                       GoogleIdentityVerifier googleIdentityVerifier, TotpService totpService,
                       AdminEmergencyRecoveryService adminEmergencyRecoveryService, TransactionTemplate transactionTemplate,
                       DeviceHistoryService deviceHistoryService, TrustedDeviceService trustedDeviceService,
                       LoginLockAudit loginLockAudit, DynamicParameters dynamicParametersCache) {
        this.credentials = credentialService;
        this.secondFactor = secondFactorProvider;
        this.tokens = tokenService;
        this.store = tokenStore;
        this.ephemeralTokens = ephemeralTokenService;
        this.jwt = jwtProperties;
        this.rate = rateLimitProperties;
        this.otpProps = otpProperties;
        this.geo = geoLocator;
        this.googleVerifier = googleIdentityVerifier;
        this.deviceHistory = deviceHistoryService;
        this.totp = totpService;
        this.emergencyRecovery = adminEmergencyRecoveryService;
        this.verificationTransaction = transactionTemplate;
        this.trustedDevices = trustedDeviceService;
        this.lockAudit = loginLockAudit;
        this.dynamicParameters = dynamicParametersCache;
    }

    /**
 * Phase 1: validates credentials and triggers 2FA. Does NOT issue tokens.
 *
 * @param email the login email, case-insensitive
 * @param password the plain password
 * @return the challenge id to send back with the 2FA code
 */
    @Transactional
    public LoginResponse login(String email, String password) {
        return login(email, password, null);
    }

    /** Organization-scoped login kept for callers that always require 2FA.
     * @param email account email
     * @param password plain password
     * @param organizationId organization scope, or null for platform accounts
     * @return the 2FA challenge
     */
    @Transactional
    public LoginResponse login(String email, String password, UUID organizationId) {
        return ((LoginResult.Challenge) login(email, password, organizationId, true,
                TrustedDeviceTransport.NONE, ClientContext.NONE)).response();
    }

    /** Phase one with trusted-device handling in the selected account namespace.
     * @param email account email
     * @param password plain password
     * @param organizationId organization scope, or null for platform accounts
     * @param forceChallenge ignore the trusted-device cookie
     * @param transport trusted-device cookie input and output
     * @param client request origin
     * @return a challenge or a trusted-device session
     */
    @Transactional
    public LoginResult login(String email, String password, UUID organizationId, boolean forceChallenge,
                             TrustedDeviceTransport transport, ClientContext client) {
        String key = namespace(organizationId) + ":" + email.toLowerCase(Locale.ROOT);

        // DEC-42: the limit is checked BEFORE spending a BCrypt (~100 ms).
        // resetOnLock=true: once a lock expires the owner must be able to try
        // the right password, and a success clears everything anyway.
        store.checkRateLimit("login", key, rate.loginWindow(), rate.loginMaxFailures(), true)
                .ifPresent(remaining -> {
                    lockAudit.locked(email.toLowerCase(Locale.ROOT), organizationId, remaining);
                    throw ApiException.tooManyAttempts(remaining);
                });

        var verifiedCredentials = credentials.verifyCredentials(email.toLowerCase(Locale.ROOT), password, organizationId);
        if (verifiedCredentials == null) {
            throw ApiException.invalidCredentials();
        }

        // A PENDING_EMAIL account has a findable row and a working password, so the
        // check above let it through: without this guard it completed the 2FA
        // challenge and left holding a token whose `est` claim reads PENDING_EMAIL.
        //
        // Placed AFTER the null check on purpose. Before it, a wrong password against
        // a PENDING_EMAIL address would answer 403 while an unregistered address
        // answers 401, which is an oracle for who is registered.
        // SUSPENDED is refused here too, before any second-factor code is sent.
        // DEACTIVATED needs no guard here: deactivate() sets deleted_at, so the row
        // is unfindable and the check above already refused it. PENDING_COURSE must
        // keep completing the login, so this cannot become an "anything but ACTIVE".
        //
        // A correct password does not consume the budget, and forgives past
        // offenses: strikes and any running lock are cleared too. Cleared BEFORE the
        // state check, so a refused account retrying with its right password never
        // walks into too-many-attempts, nor carries a lock past its reactivation.
        store.clearRateLimit("login", key);
        refuseUnusableAccount(verifiedCredentials.accountStatus());

        // DEC-56: the password is right and the account may log in; only now may the cookie
        // of THIS user decide whether a code is asked. force_challenge never reads it.
        if (!forceChallenge && trustedDevices.tryConsume(verifiedCredentials.userId(), transport, client)) {
            return new LoginResult.Session(completeLogin(verifiedCredentials.userId(), client));
        }

        return startSecondFactor(key, verifiedCredentials.userId(), verifiedCredentials.email(),
                verifiedCredentials.firstNames(), verifiedCredentials.mustChangePassword(), organizationId, false);
    }

    /**
     * Opens the second-factor challenge of an account whose first factor was already checked: the
     * password at {@code login}, the Google account at {@code loginWithGoogle}.
     *
     * @param key rate-limit key of the account inside its namespace
     * @param userId the account that must answer the challenge
     * @param email the account's institutional email
     * @param firstNames the account's first names, for the mail
     * @param mustChangePassword whether a forced password change is pending
     * @param organizationId organization scope, or null for platform accounts
     * @param fromGoogle whether a Google sign-in opens the challenge: then the Gmail that signed in is not
     *     offered as the other mailbox
     * @return the challenge, as the client receives it
     */
    private LoginResult startSecondFactor(String key, UUID userId, String email, String firstNames,
                                          boolean mustChangePassword, UUID organizationId, boolean fromGoogle) {
        // Limit ISSUED challenges. A correct password is no longer enough to send
        // unlimited emails: someone who stole it could flood the account owner's
        // inbox, even though that owner is precisely who 2FA must protect.
        // This budget is separate from login failures. If they shared a key, a
        // successful login would clear it and make the limit ineffective.
        store.checkRateLimit("2fa", key, rate.twoFactorWindow(), rate.twoFactorMaxChallenges(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        // A forced password change ends every trusted device (DEC-56) a moment later, so offering to
        // remember this browser now would only promise something that is revoked right away.
        boolean offerRemember = trustedDevices.allowed(userId) && !mustChangePassword;
        String challengeId = UUID.randomUUID().toString();
        // The challenge and code must have the SAME lifetime. With a hardcoded
        // five-minute value, raising users.otp.two-factor-ttl to PT10M broke every
        // login between minutes 5 and 10: live code, expired challenge, invalid-code.
        // It was a configuration-only change with no compiler or test warning.
        ephemeralTokens.save(challengeKey(challengeId, organizationId), userId.toString(),
                otpProps.twoFactorTtl());
        ephemeralTokens.save(channelKey(challengeId, organizationId), DeliveryChannel.INSTITUTIONAL.name(),
                otpProps.twoFactorTtl());
        if (fromGoogle) {
            ephemeralTokens.save(sourceKey(challengeId, organizationId), CHALLENGE_SOURCE_GOOGLE,
                    otpProps.twoFactorTtl());
        }
        // The router decides once and says which factor it started. With TOTP it
        // sent nothing: the code is already on the phone.
        SecondFactorMethod method = secondFactor.begin(userId,
                email, firstNames);
        if (method == SecondFactorMethod.TOTP) {
            return new LoginResult.Challenge(new LoginResponse(challengeId,
                    "Ingresá el código de tu app de autenticación.", null, null, false,
                    SecondFactorMethod.TOTP, offerRemember));
        }
        // The Gmail that signed in is the first factor: it cannot also be where the second one arrives.
        boolean alternate = credentials.backupMailbox(userId).verified()
                && !(fromGoogle && credentials.isGoogleBackup(userId));
        return new LoginResult.Challenge(new LoginResponse(challengeId, "Te enviamos un code por email.",
                EmailMask.of(email), DeliveryChannel.INSTITUTIONAL, alternate,
                SecondFactorMethod.EMAIL, offerRemember));
    }

    /**
 * Sends a fresh login code to the institutional mailbox or to the verified
 * backup. Repeating a channel sends to that same mailbox again.
 *
 * @param challengeId the open challenge
 * @param channel the mailbox that should receive the code
 * @return where the code was sent
 */
    @Transactional
    public AlternateCodeResponse sendAlternateCode(String challengeId, DeliveryChannel channel) {
        return sendAlternateCode(challengeId, channel, null);
    }

    /**
 * Resends a factor code only when the supplied namespace owns the challenge.
     * @param challengeId the identifier of the pending challenge.
     * @param channel the channel used to send the code.
     * @param organizationId the organization identifier that scopes the operation.
     * @return the delivery status and remaining challenge lifetime.
 */
    @Transactional
    public AlternateCodeResponse sendAlternateCode(String challengeId, DeliveryChannel channel, UUID organizationId) {
        UUID userId = ephemeralTokens.find(challengeKey(challengeId, organizationId))
                .map(UUID::fromString)
                .orElseThrow(ApiException::invalidCode);
        // A challenge opened before a suspension can no longer issue tokens: it must not
        // keep mailing codes or renewing its TTL either. Read without an exception, so a
        // deleted account still falls through to invalid-code below, like an unknown challenge.
        if (credentials.isSuspended(userId)) {
            throw ApiException.forAccountStatus(AccountStatus.SUSPENDED);
        }
        // No code is mailed to an app user, so there is nothing to send elsewhere.
        // It answers like an unknown challenge and spends none of the 2fa budget.
        if (totp.isActive(userId)) {
            throw ApiException.invalidCode();
        }
        // A Google challenge cannot send its code to the Gmail that signed the person in: whoever holds that
        // Google account would read the second factor in the same account that was the first one. It
        // answers like an unknown challenge and spends none of the 2fa budget.
        boolean fromGoogle = cameFromGoogle(challengeId, organizationId);
        if (channel == DeliveryChannel.SECONDARY && fromGoogle && credentials.isGoogleBackup(userId)) {
            throw ApiException.invalidCode();
        }
        var backup = credentials.backupMailbox(userId);
        if (backup.accountEmail() == null) {
            throw ApiException.invalidCode();
        }
        if (channel == DeliveryChannel.SECONDARY && !backup.verified()) {
            throw ApiException.secondaryNotVerified();
        }
        store.checkRateLimit("2fa", namespace(organizationId) + ":" + backup.accountEmail(), rate.twoFactorWindow(),
                        rate.twoFactorMaxChallenges(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
        String destination = channel == DeliveryChannel.SECONDARY ? backup.email() : backup.accountEmail();
        ephemeralTokens.save(challengeKey(challengeId, organizationId), userId.toString(), otpProps.twoFactorTtl());
        ephemeralTokens.save(channelKey(challengeId, organizationId), channel.name(), otpProps.twoFactorTtl());
        if (fromGoogle) {
            // Renewed with the other two, and last: the mark must never expire before the challenge does,
            // or the Gmail rule above would stop applying to a challenge that is still alive.
            ephemeralTokens.save(sourceKey(challengeId, organizationId), CHALLENGE_SOURCE_GOOGLE,
                    otpProps.twoFactorTtl());
        }
        secondFactor.generateChallenge(userId, destination, backup.firstNames());
        return new AlternateCodeResponse(EmailMask.of(destination), channel, backup.verified());
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    private static String challengeKey(String challengeId, UUID organizationId) {
        return CHALLENGE_KEY + namespace(organizationId) + ":" + challengeId;
    }

    private static String channelKey(String challengeId, UUID organizationId) {
        return "desafio-canal:" + namespace(organizationId) + ":" + challengeId;
    }

    private static String sourceKey(String challengeId, UUID organizationId) {
        return "desafio-origen:" + namespace(organizationId) + ":" + challengeId;
    }

    private boolean cameFromGoogle(String challengeId, UUID organizationId) {
        return ephemeralTokens.find(sourceKey(challengeId, organizationId))
                .filter(CHALLENGE_SOURCE_GOOGLE::equals).isPresent();
    }

    /**
     * Phase 2: verifies the code and only then issues tokens.
     *
     * <p>Both overloads use the same explicit transaction boundaries, including
     * self-invocation. Emergency admission must not hold an outer JDBC connection.
     *
     * @param challengeId the challenge id returned by {@link #login}
     * @param code the 2FA code the user received
     * @return the new access and refresh tokens
     */
    public TokenResponse verifyTwoFactor(String challengeId, String code) {
        return verifyTwoFactor(challengeId, code, ClientContext.NONE);
    }

    /**
     * Phase two with request origin; retained for callers that do not use trusted devices.
     * @param challengeId open challenge identifier
     * @param code submitted factor
     * @param client request origin
     * @return issued tokens
     */
    public TokenResponse verifyTwoFactor(String challengeId, String code, ClientContext client) {
        return verifyTwoFactor(challengeId, code, null, client, false, TrustedDeviceTransport.NONE).tokens();
    }

    /**
     * Phase two in the organization namespace that issued the challenge.
     * @param challengeId open challenge identifier
     * @param code submitted factor
     * @param organizationId organization scope, or null for platform accounts
     * @param client request origin
     * @return issued tokens
     */
    public TokenResponse verifyTwoFactor(String challengeId, String code, UUID organizationId,
                                         ClientContext client) {
        return verifyTwoFactor(challengeId, code, organizationId, client, false, TrustedDeviceTransport.NONE).tokens();
    }

    /**
     * Phase two can remember the browser (DEC-56); emergency codes never do, and neither does an
     * account with a forced password change pending (the change would revoke the device).
     * @param challengeId open challenge identifier
     * @param code submitted factor
     * @param organizationId organization scope, or null for platform accounts
     * @param client request origin
     * @param remember whether to remember this browser
     * @param transport trusted-device cookie input and output
     * @return issued tokens and whether the browser was remembered
     */
    public VerifyResult verifyTwoFactor(String challengeId, String code, UUID organizationId,
                                        ClientContext client, boolean remember, TrustedDeviceTransport transport) {
        if (EmergencyCodeFormat.accepts(code)) {
            UUID userId = emergencyRecovery.consume(challengeId, code, organizationId);
            return new VerifyResult(verificationTransaction.execute(status -> completeLogin(userId, client)), false);
        }
        return verificationTransaction.execute(status -> {
            String key = challengeKey(challengeId, organizationId);
            UUID userId = ephemeralTokens.find(key)
                    .map(UUID::fromString)
                    .orElseThrow(ApiException::invalidCode);
            secondFactor.verify(userId, code);
            ephemeralTokens.consume(key);
            ephemeralTokens.consume(channelKey(challengeId, organizationId));
            ephemeralTokens.consume(sourceKey(challengeId, organizationId));
            TokenResponse issued = completeLogin(userId, client);
            // The offer is hidden at login, but the flag in the body is client-controlled: the
            // eligibility is decided again here, so a forced change never leaves a trusted device.
            boolean eligible = remember && !credentials.tokenData(userId).mustChangePassword();
            return new VerifyResult(issued, eligible && trustedDevices.remember(userId, transport, client));
        });
    }

    private TokenResponse completeLogin(UUID userId, ClientContext client) {
        // The state may have changed since the password step (a suspension in between).
        // Checked before recording: recordAccess runs in its own transaction, so a
        // refusal after it would leave an access that never happened.
        refuseUnusableAccount(credentials.tokenData(userId).accountStatus());
        // HU #4075 - this IS the login: `login()` above only checked the
        // password, before the second factor. Never throws: a failure to record
        // the timestamps must not fail a login whose challenge is already consumed.
        credentials.recordLogin(userId);
        // HU #4068 & #4076 - recorded, with the new-device alert, in this transaction.
        credentials.recordLoginHistory(userId, client, LoginAlertPolicy.NOTIFY_IF_NEW);

        return issueTokenPair(userId, client);
    }

    /**
 * Signs in with a Google account that is already linked to an account. It
 * looks the account up by Google's id and never by address, never creates
 * an account and never links one. Google replaces the password, not the
 * second factor: it is asked like after a password, with the account's email
 * code or, when it has TOTP active, the code of its authenticator app. A browser
 * that is already a trusted device of the account (DEC-56) skips it, exactly as
 * it does after a password.
 *
 * <p>The attempts are counted per Google id, once for every valid token and
 * before the account is looked up. A token that matches no account keeps
 * counting; one that matches an account clears the count, even when the
 * account's state then refuses it (pending e-mail or suspended).
 *
 * <p>If Google now reports another address for the same account, the stored
 * address follows it, unless it cannot be used; in that case there is no
 * session and the link is kept.
 *
 * @param credential the ID token Google returned to the client
 * @param client the caller's address and user agent
 * @param transport trusted-device cookie input and output
 * @return a second-factor challenge, or a session when the browser is a trusted device
 */
    @Transactional
    public LoginResult loginWithGoogle(String credential, ClientContext client, TrustedDeviceTransport transport) {
        return loginWithGoogle(credential, client, null, transport);
    }

    /**
 * Signs in with a provider identity in the selected organization namespace.
     * @param client the client address and user agent.
     * @param credential the identity credential supplied by the user.
     * @param organizationId the organization identifier that scopes the operation.
     * @param transport trusted-device cookie input and output.
     * @return a second-factor challenge, or a session when the browser is a trusted device.
 */
    @Transactional
    public LoginResult loginWithGoogle(String credential, ClientContext client, UUID organizationId,
                                       TrustedDeviceTransport transport) {
        GoogleIdentity identity = googleVerifier.verify(credential);
        // The token carries the id, so the budget can be keyed on it. A token that does
        // not verify has none, and the gateway limits that case by IP.
        store.checkRateLimit(GOOGLE_LOGIN_BUCKET, namespace(organizationId) + ":" + identity.subject(), rate.loginWindow(),
                        rate.loginMaxFailures(), true)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        var account = credentials.findByGoogleSub(identity.subject(), organizationId)
                .orElseThrow(ApiException::googleNotLinked);
        // The Google identity is proven and belongs to this account: as with a right
        // password, the count is cleared before the state check refuses it.
        store.clearRateLimit(GOOGLE_LOGIN_BUCKET, namespace(organizationId) + ":" + identity.subject());
        refuseUnusableAccount(account.accountStatus());
        credentials.followGoogleEmail(account.userId(), identity.subject(), identity.email());
        // DEC-56: the Google account is right and the account may log in; only now may the cookie
        // of THIS user decide whether a code is asked.
        if (trustedDevices.tryConsume(account.userId(), transport, client)) {
            return new LoginResult.Session(completeLogin(account.userId(), client));
        }
        String key = namespace(organizationId) + ":" + account.email().toLowerCase(Locale.ROOT);
        return startSecondFactor(key, account.userId(), account.email(), account.firstNames(),
                account.mustChangePassword(), organizationId, true);
    }

    /**
 * Creates a new independently revocable session after the second factor.
 *
 * <p>The account-state check ({@code PENDING_EMAIL} and {@code SUSPENDED}
 * answer 403, see {@code refuseUnusableAccount}) has to fire BEFORE the Redis write.
 * {@link #issueWithSessionId} is the chokepoint that every path (phase two
 * of the login, a direct {@code issueTokenPair} call, a refresh) crosses
 * before signing a token, but the guard there throws AFTER the state has
 * already been read, which is fine for tokens signed in memory and not
 * fine for {@code saveSession}, which is a Redis write that
 * {@code @Transactional} does not roll back. A guard that throws after
 * the write leaves the account with a session pointing at a sid that
 * never received a token: the wire says 403 and Redis says "this user
 * has a session". A subsequent refresh could then operate on a session
 * that never received credentials, which is both a denial of service and
 * an inconsistent Redis state.
 *
 * <p>The second {@code tokenData()} call inside {@code issueWithSessionId}
 * is free: it joins this same persistence context, so JPA first-level
 * cache returns the same record without a second query, and the
 * chokepoint is kept as defense in depth.
 *
 * @param userId the user who completed the login
 * @return the new access and refresh tokens
 */
    @Transactional
    public TokenResponse issueTokenPair(UUID userId) {
        return issueTokenPair(userId, ClientContext.NONE);
    }

    private TokenResponse issueTokenPair(UUID userId, ClientContext client) {
        // Order matters: this read has to happen BEFORE saveSession.
        var tokenData = credentials.tokenData(userId);
        refuseUnusableAccount(tokenData.accountStatus());
        String sid = UUID.randomUUID().toString();
        String familyId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        GeoLocation place = client == null || client.ipAddress() == null
                ? new GeoLocation(null, null)
                : geo.locate(client.ipAddress());
        // Bounded by the refresh lifetime: nothing outlives a refresh token,
        // so a session nobody refreshed in that long is unreachable anyway.
        // Without a TTL the key was immortal, one per session that was never closed,
        // and never logged out, for as long as the instance lives, and the AOF
        // makes them survive restarts too.
        store.saveSession(userId, new TokenStore.SessionData(sid, familyId,
                client == null ? null : client.userAgent(),
                client == null ? null : client.ipAddress(),
                place.country(), place.city(), now, now), dynamicParameters.refreshTtl());
        TokenResponse issued = issueWithSessionId(userId, sid, familyId);
        // After the session is stored: the pair is then never older than its session, which is
        // how the attendance rules tell a device this login introduced from one already known.
        deviceHistory.recordLogin(userId, client == null ? null : client.deviceId());
        return issued;
    }

    /**
 * Magic-link login: records the access history and issues the pair with
 * the same guards as the 2FA verification; joins the redeem transaction.
 * @param userId the account the invitation belongs to
 * @param client where the request came from
 * @return the new access and refresh tokens
 */
    @Transactional
    public TokenResponse issueInvitationSession(UUID userId, ClientContext client) {
        credentials.recordLogin(userId);
        credentials.recordLoginHistory(userId, client, LoginAlertPolicy.RECORD_ONLY);
        return issueTokenPair(userId, client);
    }

    /**
 * Issues a token pair bound to an existing session and refresh family.
 *
 * @param userId the token owner
 * @param sid the session id the tokens belong to
 * @param familyId the refresh token family
 * @return the new access and refresh tokens
 */
    TokenResponse issueWithSessionId(UUID userId, String sid, String familyId) {
        return issue(userId, sid, familyId, UUID.randomUUID().toString(), true);
    }

    /**
 * Signs the access token and pairs it with the given refresh identifier.
 *
 * @param userId the token owner
 * @param sid the session id the tokens belong to
 * @param familyId the refresh token family
 * @param refreshJti the refresh identifier handed to the browser
 * @param storeRefresh false when another request already stores that identifier
 * @return the new access and refresh tokens
 */
    private TokenResponse issue(UUID userId, String sid, String familyId, String refreshJti, boolean storeRefresh) {
        var tokenData = credentials.tokenData(userId);   // See Task 14, Step 3.

        // The chokepoint. Every token this service signs is built here, whoever
        // asked for it: phase two of the login, a direct issueTokenPair call, or a
        // refresh. The guard in login() covers only the password step, which left
        // the other two open. A refresh token lives 7 DAYS, so one minted while
        // the account could still get one went on producing `est=PENDING_EMAIL`
        // access tokens for that whole window, and every refresh slid the window
        // forward again. A SUSPENDED account is refused for the same reason.
        //
        // DEACTIVATED needs no check here: tokenData() reads through
        // findByIdAndDeletedAtIsNull and deactivate() sets deleted_at, so a
        // deleted account already failed the line above. PENDING_COURSE must keep
        // receiving tokens, hence the exact-state test and never "anything that
        // is not ACTIVE".
        refuseUnusableAccount(tokenData.accountStatus());

        TokenClaims claims = TokenClaims.forPerson(userId, tokenData.roles(), sid,
                tokenData.accountStatus(), tokenData.mustChangePassword(), tokenData.firstLogin(),
                tokenData.organizationId()).build();

        if (storeRefresh) {
            store.saveRefresh(refreshJti,
                    new TokenStore.RefreshData(userId, sid, familyId, tokenData.organizationId()),
                    dynamicParameters.refreshTtl());
        }

        return new TokenResponse(tokens.signPersonToken(claims), refreshJti, jwt.accessTtl().toSeconds());
    }

    /**
     * DEC-22 - rotates the refresh token in four steps; step 3 also checks
     * that the token's session is still the current one.
     * @param refreshToken the refresh identifier presented by the browser.
     * @return the new access and refresh tokens.
 */
    @Transactional
    public TokenResponse refresh(String refreshToken) {
        return refresh(refreshToken, null);
    }

    /** Rotates only when the token namespace matches the public route context.
     * @param refreshJti the refresh identifier presented by the browser
     * @param expectedOrganizationId organization selected by the route, or null for platform
     * @return the new access and refresh tokens
     */
    @Transactional
    public TokenResponse refresh(String refreshJti, UUID expectedOrganizationId) {
        // The browser carries an opaque refresh identifier. Its persisted record
        // binds it to the user, session, family, and organization.
        var known = store.refresh(refreshJti);
        if (known.isPresent()) {
            var data = known.get();
            if (!Objects.equals(data.organizationId(), expectedOrganizationId)) {
                throw ApiException.sessionClosed();
            }

            // Family and session checks first (no account-state oracle). A suspension
            // deletes the account's sessions, so a suspended account normally exits here
            // with session-closed; account-suspended below only answers a race.
            checkFamilyAndSession(data);

            // Check account state before consuming the refresh identifier.
            var tokenData = credentials.tokenData(data.userId());
            refuseUnusableAccount(tokenData.accountStatus());
        }

        // Rotation consumes the identifier atomically and preserves the reuse signal.
        // A retry within the grace gets the successor the first rotation issued.
        // Reuse detection: a rotated token coming back is a theft signal and the
        // whole family dies with it. The rotation exits return a SESSION type, not
        // invalid-credentials: nobody mistyped a password, the session stopped existing.
        // A DEACTIVATED user exits earlier (tokenData() is unfindable), which is
        // deliberate anti-enumeration and leaves the family untouched.
        String successorJti = UUID.randomUUID().toString();
        var rotation = store.rotateRefresh(refreshJti, successorJti, dynamicParameters.refreshTtl(),
                jwt.refreshReuseGrace());
        var data = switch (rotation) {
            case Rotated rotated -> rotated.data();
            case Retried retried -> retried.data();
            case Reused reused -> {
                store.revokeFamily(reused.familyId());
                throw ApiException.sessionClosed();
            }
            case Unknown unknown -> throw ApiException.sessionClosed();
        };

        // Re-check the organization after rotation to cover a concurrent state change.
        if (!Objects.equals(data.organizationId(), expectedOrganizationId)) {
            throw ApiException.sessionClosed();
        }
        checkFamilyAndSession(data);
        // The session is alive and being used: slide its window so it does not
        // expire underneath a refresh chain that is still going.
        store.touchSession(data.userId(), data.sid(), data.familyId(), dynamicParameters.refreshTtl());
        // The winner stores the successor; a retry only hands out the same identifier.
        return rotation instanceof Retried retried
                ? issue(data.userId(), data.sid(), data.familyId(), retried.successorJti(), false)
                : issue(data.userId(), data.sid(), data.familyId(), successorJti, true);
    }

    /**
 * Revoked family or missing session means a previous theft signal or a
 * remote close: both exit with a SESSION type, never PENDING_ACCOUNT, so a
 * stale or stolen token never learns the account state.
 *
 * @param data the refresh token metadata
 */
    private void checkFamilyAndSession(TokenStore.RefreshData data) {
        // 1-2. Revoked family means a previous theft signal.
        if (store.isFamilyRevoked(data.familyId())) {
            throw ApiException.sessionClosed();
        }

        // 3. This exact session must still be active. Other sessions owned by
        // the same user are independent and do not affect this refresh chain.
        if (store.findSession(data.userId(), data.sid()).isEmpty()) {
            store.revokeFamily(data.familyId());
            throw ApiException.sessionClosed();
        }
    }

    /**
     * Refuses the states that may not hold tokens. Callers run it only after the
     * credential checked out, so neither answer works as an enumeration oracle.
     * Exact states on purpose: PENDING_COURSE must keep receiving tokens.
     *
     * @param status the account status read for the caller
     */
    private static void refuseUnusableAccount(AccountStatus status) {
        if (status == AccountStatus.PENDING_EMAIL || status == AccountStatus.SUSPENDED) {
            throw ApiException.forAccountStatus(status);
        }
    }

    /**
 * Closes the current session. The refresh token must BELONG TO THE CALLER.
 *
 * @param userId the caller
 * @param sid the caller's current session identifier
 * @param refreshJti the caller's refresh token, or {@code null}
 */
    @Transactional
    public void logout(UUID userId, String sid, String refreshJti) {
        // Without the ownership filter, anyone who knows another user's jti
        // could terminate that user's entire token family from their own
        // session: an on-demand logout of another user.
        if (refreshJti != null) {
            store.refresh(refreshJti)
                    .filter(d -> d.userId().equals(userId))
                    .ifPresent(d -> {
                        store.revokeFamily(d.familyId());
                        store.revokeRefresh(refreshJti);
                    });
        }
        store.deleteSession(userId, sid);
    }

}
