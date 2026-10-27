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
        return ((LoginResult.Challenge) login(email, password, true, TrustedDeviceTransport.NONE,
                ClientContext.NONE)).response();
    }

    /**
     * Phase 1 with the trusted-device cookie (DEC-56): the same credential checks, then either
     * a second-factor challenge or, when this browser presented a valid cookie of the user, a
     * session. The cookie is read only after the password was verified; the password is never
     * skipped.
     *
     * @param email the login email, case-insensitive
     * @param password the plain password
     * @param forceChallenge ignore the cookie and ask the second factor in live
     * @param transport this user's trusted-device cookie, in and out
     * @param client where the request came from
     * @return the challenge, or the session of a trusted device
     */
    @Transactional
    public LoginResult login(String email, String password, boolean forceChallenge,
                             TrustedDeviceTransport transport, ClientContext client) {
        String key = email.toLowerCase(Locale.ROOT);

        // DEC-42: the limit is checked BEFORE spending a BCrypt (~100 ms).
        // resetOnLock=true: once a lock expires the owner must be able to try
        // the right password, and a success clears everything anyway.
        store.checkRateLimit("login", key, rate.loginWindow(), rate.loginMaxFailures(), true)
                .ifPresent(remaining -> {
                    lockAudit.locked(key, remaining);
                    throw ApiException.tooManyAttempts(remaining);
                });

        var verifiedCredentials = credentials.verifyCredentials(key, password);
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
        // DEACTIVATED needs no guard here: deactivate() sets deleted_at, so the row
        // is unfindable and the check above already refused it. PENDING_COURSE must
        // keep completing the login, so this cannot become an "anything but ACTIVE".
        if (verifiedCredentials.accountStatus() == AccountStatus.PENDING_EMAIL) {
            throw ApiException.pendingAccount(verifiedCredentials.accountStatus());
        }

        // A successful attempt does not consume the budget, and forgives past
        // offenses: strikes and any running lock are cleared too.
        store.clearRateLimit("login", key);

        // DEC-56: the password is right and the account may log in; only now may the cookie
        // of THIS user decide whether a code is asked. force_challenge never reads it.
        if (!forceChallenge && trustedDevices.tryConsume(verifiedCredentials.userId(), transport, client)) {
            return new LoginResult.Session(completeLogin(verifiedCredentials.userId(), client));
        }

        // Limit ISSUED challenges. A correct password is no longer enough to send
        // unlimited emails: someone who stole it could flood the account owner's
        // inbox, even though that owner is precisely who 2FA must protect.
        // This budget is separate from login failures. If they shared a key, a
        // successful login would clear it and make the limit ineffective.
        store.checkRateLimit("2fa", key, rate.twoFactorWindow(), rate.twoFactorMaxChallenges(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        String challengeId = UUID.randomUUID().toString();
        // The challenge and code must have the SAME lifetime. With a hardcoded
        // five-minute value, raising users.otp.two-factor-ttl to PT10M broke every
        // login between minutes 5 and 10: live code, expired challenge, invalid-code.
        // It was a configuration-only change with no compiler or test warning.
        ephemeralTokens.save(CHALLENGE_KEY + challengeId, verifiedCredentials.userId().toString(),
                otpProps.twoFactorTtl());
        ephemeralTokens.save(channelKey(challengeId), DeliveryChannel.INSTITUTIONAL.name(),
                otpProps.twoFactorTtl());
        // The router decides once and says which factor it started. With TOTP it
        // sent nothing: the code is already on the phone.
        SecondFactorMethod method = secondFactor.begin(verifiedCredentials.userId(),
                verifiedCredentials.email(), verifiedCredentials.firstNames());
        if (method == SecondFactorMethod.TOTP) {
            return new LoginResult.Challenge(new LoginResponse(challengeId,
                    "Ingresá el código de tu app de autenticación.", null, null, false,
                    SecondFactorMethod.TOTP, trustedDevices.allowed()));
        }
        boolean alternate = credentials.backupMailbox(verifiedCredentials.userId()).verified();
        return new LoginResult.Challenge(new LoginResponse(challengeId, "Te enviamos un code por email.",
                EmailMask.of(verifiedCredentials.email()), DeliveryChannel.INSTITUTIONAL, alternate,
                SecondFactorMethod.EMAIL, trustedDevices.allowed()));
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
        UUID userId = ephemeralTokens.find(CHALLENGE_KEY + challengeId)
                .map(UUID::fromString)
                .orElseThrow(ApiException::invalidCode);
        // No code is mailed to an app user, so there is nothing to send elsewhere.
        // It answers like an unknown challenge and spends none of the 2fa budget.
        if (totp.isActive(userId)) {
            throw ApiException.invalidCode();
        }
        var backup = credentials.backupMailbox(userId);
        if (backup.accountEmail() == null) {
            throw ApiException.invalidCode();
        }
        if (channel == DeliveryChannel.SECONDARY && !backup.verified()) {
            throw ApiException.secondaryNotVerified();
        }
        store.checkRateLimit("2fa", backup.accountEmail(), rate.twoFactorWindow(),
                        rate.twoFactorMaxChallenges(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
        String destination = channel == DeliveryChannel.SECONDARY ? backup.email() : backup.accountEmail();
        ephemeralTokens.save(CHALLENGE_KEY + challengeId, userId.toString(), otpProps.twoFactorTtl());
        ephemeralTokens.save(channelKey(challengeId), channel.name(), otpProps.twoFactorTtl());
        secondFactor.generateChallenge(userId, destination, backup.firstNames());
        return new AlternateCodeResponse(EmailMask.of(destination), channel, backup.verified());
    }

    private static String channelKey(String challengeId) {
        return "desafio-canal:" + challengeId;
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
     * Phase 2 with the origin of the request, so the login can be added to the
     * user's access history (HU #4068).
     *
     * @param challengeId the challenge id returned by {@link #login}
     * @param code the 2FA code the user received
     * @param client where the request came from
     * @return the new access and refresh tokens
     */
    public TokenResponse verifyTwoFactor(String challengeId, String code, ClientContext client) {
        return verifyTwoFactor(challengeId, code, client, false, TrustedDeviceTransport.NONE).tokens();
    }

    /**
     * Phase 2 that can also remember the browser (DEC-56). The device is remembered in the
     * transaction of the verification, best-effort: it never fails the login. An emergency code
     * never remembers a device.
     *
     * @param challengeId the challenge id returned by {@link #login}
     * @param code the 2FA code the user received
     * @param client where the request came from
     * @param remember whether the user asked to remember this browser
     * @param transport this user's trusted-device cookie, in and out
     * @return the issued tokens and whether the browser is now a trusted device
     */
    public VerifyResult verifyTwoFactor(String challengeId, String code, ClientContext client,
                                        boolean remember, TrustedDeviceTransport transport) {
        if (EmergencyCodeFormat.accepts(code)) {
            UUID userId = emergencyRecovery.consume(challengeId, code);
            return new VerifyResult(verificationTransaction.execute(status -> completeLogin(userId, client)), false);
        }
        return verificationTransaction.execute(status -> {
            UUID userId = ephemeralTokens.find(CHALLENGE_KEY + challengeId)
                    .map(UUID::fromString)
                    .orElseThrow(ApiException::invalidCode);
            secondFactor.verify(userId, code);
            ephemeralTokens.consume(CHALLENGE_KEY + challengeId);
            ephemeralTokens.consume(channelKey(challengeId));
            TokenResponse issued = completeLogin(userId, client);
            return new VerifyResult(issued, remember && trustedDevices.remember(userId, transport, client));
        });
    }

    private TokenResponse completeLogin(UUID userId, ClientContext client) {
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
     * an account and never links one. No code is sent to any mailbox: whoever
     * holds that Google account signs in without a password and without a code.
     *
     * <p>A second factor is not asked here either, not even when the account has
     * TOTP active: signing in with Google is its own factor, by a product
     * decision (see {@code docs/SPEC-totp-second-factor.md}). Enforcing TOTP
     * here is a separate change to this method and to the contract of the route.
     *
     * <p>The attempts are counted per Google id, once for every valid token and
     * before the account is looked up. Only a sign-in that issues a session
     * clears the count, so a token that matches no account (or one whose account
     * cannot sign in) keeps counting.
     *
     * <p>If Google now reports another address for the same account, the stored
     * address follows it, unless it cannot be used; in that case there is no
     * session and the link is kept.
     *
     * @param credential the ID token Google returned to the client
     * @param client the caller's address and user agent
     * @return the same session a correct second-factor code issues
     */
    @Transactional
    public TokenResponse loginWithGoogle(String credential, ClientContext client) {
        GoogleIdentity identity = googleVerifier.verify(credential);
        // The token carries the id, so the budget can be keyed on it. A token that does
        // not verify has none, and the gateway limits that case by IP.
        store.checkRateLimit(GOOGLE_LOGIN_BUCKET, identity.subject(), rate.loginWindow(),
                        rate.loginMaxFailures(), true)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        var account = credentials.findByGoogleSub(identity.subject())
                .orElseThrow(ApiException::googleNotLinked);
        if (account.accountStatus() == AccountStatus.PENDING_EMAIL) {
            throw ApiException.pendingAccount(account.accountStatus());
        }
        credentials.followGoogleEmail(account.userId(), identity.subject(), identity.email());

        store.clearRateLimit(GOOGLE_LOGIN_BUCKET, identity.subject());
        credentials.recordLogin(account.userId());
        credentials.recordLoginHistory(account.userId(), client, LoginAlertPolicy.NOTIFY_IF_NEW);
        return issueTokenPair(account.userId(), client);
    }

    /**
     * Creates a new independently revocable session after the second factor.
     *
     * <p>The {@code PENDING_EMAIL} check has to fire BEFORE the Redis write.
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
        if (tokenData.accountStatus() == AccountStatus.PENDING_EMAIL) {
            throw ApiException.pendingAccount(tokenData.accountStatus());
        }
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
        var tokenData = credentials.tokenData(userId);   // See Task 14, Step 3.

        // The chokepoint. Every token this service signs is built here, whoever
        // asked for it: phase two of the login, a direct issueTokenPair call, or a
        // refresh. The guard in login() covers only the password step, which left
        // the other two open. A refresh token lives 7 DAYS, so one minted while
        // the account could still get one went on producing `est=PENDING_EMAIL`
        // access tokens for that whole window, and every refresh slid the window
        // forward again.
        //
        // DEACTIVATED needs no check here: tokenData() reads through
        // findByIdAndDeletedAtIsNull and deactivate() sets deleted_at, so a
        // deleted account already failed the line above. PENDING_COURSE must keep
        // receiving tokens, hence the exact-state test and never "anything that
        // is not ACTIVE".
        if (tokenData.accountStatus() == AccountStatus.PENDING_EMAIL) {
            throw ApiException.pendingAccount(tokenData.accountStatus());
        }

        TokenClaims claims = TokenClaims.forPerson(userId, tokenData.roles(), sid,
                tokenData.accountStatus(), tokenData.mustChangePassword(), tokenData.firstLogin()).build();

        String refreshJti = UUID.randomUUID().toString();
        store.saveRefresh(refreshJti,
                new TokenStore.RefreshData(userId, sid, familyId), dynamicParameters.refreshTtl());

        return new TokenResponse(tokens.signPersonToken(claims), refreshJti, jwt.accessTtl().toSeconds());
    }

    /**
     * DEC-22 - rotates the refresh token in four steps; step 3 also checks
     * that the token's session is still the current one.
     *
     * @param refreshJti the refresh token being exchanged
     * @return the new access and refresh tokens
     */
    @Transactional
    public TokenResponse refresh(String refreshJti) {
        // The PENDING_EMAIL check has to fire BEFORE rotateRefresh, which reads
        // the presented token, deletes it and leaves the "already rotated"
        // marker in ONE Lua call (RedisTokenStore). A guard that throws after
        // it converts the 403 into a self-DoS of a legitimate session: the
        // honest client retries the refresh, the retry sees the marker, the
        // store takes that as a theft signal and revokes the whole family.
        //
        // It also has to fire AFTER the family and session checks: a token
        // whose family is revoked or whose session was closed must answer
        // sessionClosed -- telling the holder of a stale or stolen token that
        // the account is PENDING_EMAIL would be an oracle.
        //
        // store.refresh() is a GET, not a consume: it lets us run the family
        // and session checks and the precheck on the SAME data the rotation
        // will consume, without touching Redis state. A missing token may be
        // either unknown OR already rotated (deleted, only the marker remains),
        // and falling into the switch below is the only place that
        // distinguishes the two and owns reuse detection. Short-circuiting
        // here would break the theft signal: any caller that did not see a
        // token would get sessionClosed without the family being revoked.
        var known = store.refresh(refreshJti);
        if (known.isPresent()) {
            var data = known.get();

            // Family and session checks first (no account-state oracle).
            checkFamilyAndSession(data);

            // The PENDING_EMAIL precheck: after the checks, before the consume.
            // The chokepoint guard in issueWithSessionId stays as defense in
            // depth; this second tokenData() call is free because it joins the
            // same persistence context (JPA first-level cache).
            var tokenData = credentials.tokenData(data.userId());
            if (tokenData.accountStatus() == AccountStatus.PENDING_EMAIL) {
                throw ApiException.pendingAccount(tokenData.accountStatus());
            }
        }

        // Step 3 is the one this spec adds over the flow manifest section 10
        // ("checking here or letting it fail at the gateway are equivalent").
        // They are NOT: the refresh lives 7 DAYS. Without the check, a
        // closed device retains a long-lived, stealable credential tied to a
        // session that no longer exists.
        //
        // Reuse detection: a rotated token coming back is a theft signal. The
        // whole family dies with it. Consuming the token is ONE atomic store
        // call, so of any number of concurrent requests only one gets the data.
        //
        // The rotation exits below return a SESSION type, not invalid-credentials:
        // nobody mistyped a password, the session stopped existing. The frontend
        // branches on type, and with invalid-credentials it would show "wrong
        // username or password" in a flow where neither was requested.
        //
        // The one exception is a DEACTIVATED user, which exits EARLIER (the
        // precheck above): tokenData() reads through findByIdAndDeletedAtIsNull
        // and deactivate() sets deleted_at, so the account is unfindable and the
        // call throws invalid-credentials before any rotation. That is deliberate
        // anti-enumeration — a deactivated account is indistinguishable from an
        // unknown one — and it leaves the family untouched: the account is gone
        // and the token can never produce a session again.
        var data = switch (store.rotateRefresh(refreshJti, dynamicParameters.refreshTtl())) {
            case Rotated rotated -> rotated.data();
            case Reused reused -> {
                store.revokeFamily(reused.familyId());
                throw ApiException.sessionClosed();
            }
            case Unknown unknown -> throw ApiException.sessionClosed();
        };

        // 1-2. Revoked family means a previous theft signal. Re-checked on the
        // consumed data: the precheck above ran on the GET, and the rotation is
        // the authority that actually consumed the token.
        checkFamilyAndSession(data);

        // The session is alive and being used: slide its window so it does not
        // expire underneath a refresh chain that is still going. The metadata
        // changes, but the sid and refresh family remain stable.
        store.touchSession(data.userId(), data.sid(), data.familyId(), dynamicParameters.refreshTtl());

        // 4. Rotate the REFRESH (not the sid): the old token was already consumed
        // above, and the marker it left flags the family for the refresh life.
        return issueWithSessionId(data.userId(), data.sid(), data.familyId());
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
