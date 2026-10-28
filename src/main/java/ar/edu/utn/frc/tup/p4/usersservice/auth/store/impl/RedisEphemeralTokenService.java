package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

/**
 * The boundary lives in {@code auth/}, so delegating to {@code TokenStore} and
 * {@code SecondFactorProvider} from here crosses nothing: both are
 * {@code auth/} talking to {@code auth/}. That is the whole point — it keeps
 * those two out of {@code users/}, where SPEC §5.3 rule U4 forbids them.
 */
@Component
@SuppressWarnings("PMD.CommentSize") // Required boundary method tags exceed PMD's line cap.
public class RedisEphemeralTokenService implements EphemeralTokenService {

    /**
 * INCR followed by EXPIRE only when the counter was created: a crash
 * between the two commands cannot leave a counter without expiry. Same
 * shape as {@code OtpService.INCR_WITH_TTL}.
 */
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            """
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return n
            """,
            Long.class);

    /** Claims the organization on a live invitation and rewrites its state atomically. */
    private static final DefaultRedisScript<Long> CLAIM_AND_REPLACE = new DefaultRedisScript<>(
            """
            if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
            local claim = redis.call('GET', KEYS[2])
            if claim and claim ~= ARGV[1] then return -1 end
            if not claim then redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[3]) end
            redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
            return 1
            """,
            Long.class);

    /**
     * DECR only when the counter exists and is positive: an expired counter is not
     * recreated without a TTL, and a non-numeric value is left untouched.
     */
    private static final DefaultRedisScript<Long> DECR_IF_POSITIVE = new DefaultRedisScript<>(
            """
            local n = tonumber(redis.call('GET', KEYS[1]))
            if n == nil or n <= 0 then
              return -1
            end
            return redis.call('DECR', KEYS[1])
            """,
            Long.class);

    /**
     * Compare-and-set that never resurrects a deleted entry and never moves
     * its expiry: GET and SET run in one script, and KEEPTTL keeps the TTL the
     * key already had (a plain SET would drop it or re-apply a stale one).
     */
    private static final DefaultRedisScript<Long> REPLACE_IF_UNCHANGED = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
              return 0
            end
            redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
            return 1
            """,
            Long.class);

    /** Redis-backed storage for ephemeral values and counters. */
    private final StringRedisTemplate redis;

    /** Store for sessions and usage counters. */
    private final TokenStore tokens;

    /** Verifier for second-factor codes. */
    private final SecondFactorProvider secondFactor;

    /** Shared six-digit code engine. Reached from users only through this adapter. */
    private final OtpService otp;
    /** Signs and verifies provider-link state. */
    private final TokenService tokenService;

    /**
 * Creates the adapter over the {@code auth/} stores.
 *
 * @param redisTemplate the Redis template for ephemeral values
 * @param tokenStore the store for sessions and usage counters
 * @param secondFactorProvider the second-factor verification provider
 * @param otpService the shared one-time-code engine
 * @param signedTokens the signed token service used to verify provider state.
 */
    public RedisEphemeralTokenService(StringRedisTemplate redisTemplate, TokenStore tokenStore,
                                      SecondFactorProvider secondFactorProvider, OtpService otpService,
                                      TokenService signedTokens) {
        this.redis = redisTemplate;
        this.tokens = tokenStore;
        this.secondFactor = secondFactorProvider;
        this.otp = otpService;
        this.tokenService = signedTokens;
    }

    /** Signs and stores a one-time state for a provider link.
     *
     * @implSpec Overrides must persist the state identifier until its signed token expires.
     * @param userId account that owns the provider link
     * @param organizationId organization scope, or null for a platform account
     * @param provider identity provider name
     * @param ttl lifetime of the state
     * @return the signed state sent through the provider flow
     */
    @Override
    public String issueProviderState(UUID userId, UUID organizationId, String provider, Duration ttl) {
        String state = tokenService.issueProviderState(userId, organizationId, provider, ttl);
        TokenService.ProviderState verified = tokenService.verifyProviderState(state);
        redis.opsForValue().set(providerStateKey(verified.jti()), "1", ttl);
        return state;
    }

    /** Consumes provider state and verifies its account, organization and provider.
     *
     * @implSpec Overrides must preserve the single-use claim and reject mismatched identities.
     * @param state signed provider state
     * @param expectedUserId account expected to own the state
     * @param expectedOrganizationId organization expected to own the state, or null for platform
     * @param expectedProvider provider expected for the callback
     */
    @Override
    public void consumeProviderState(String state, UUID expectedUserId, UUID expectedOrganizationId,
                                     String expectedProvider) {
        TokenService.ProviderState verified;
        try {
            verified = tokenService.verifyProviderState(state);
        } catch (RuntimeException invalid) {
            var error = ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.invalidLinkState();
            error.initCause(invalid);
            throw error;
        }
        if (redis.opsForValue().getAndDelete(providerStateKey(verified.jti())) == null) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.invalidLinkState();
        }
        if (!expectedProvider.equalsIgnoreCase(verified.provider())
                || !java.util.Objects.equals(expectedOrganizationId, verified.organizationId())) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.invalidLinkState();
        }
        if (!expectedUserId.equals(verified.userId())) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.linkUserMismatch();
        }
    }

    /**
 * Stores a value under the key with a time-to-live.
 *
 * @param key the Redis key
 * @param value the value to store
 * @param ttl the time-to-live of the entry
 */
    @Override
    public void save(String key, String value, Duration ttl) {
        redis.opsForValue().set(key, value, ttl);
    }

    private static String providerStateKey(String jti) {
        return "oauth:provider-state:" + jti;
    }

    /** Atomically claims one value and replaces it while preserving its lifetime.
     *
     * @implSpec Overrides must implement the claim and replacement as one atomic operation.
     * @param valueKey Redis key containing the original value
     * @param claimKey Redis key used to coordinate the claim
     * @param claimValue expected claim marker
     * @param replacement value written when the claim succeeds
     * @param ttl lifetime of the replacement
     * @return whether this call claimed and replaced the value
     */
    @Override
    public boolean claimAndReplace(String valueKey, String claimKey, String claimValue,
                                   String replacement, Duration ttl) {
        Long result = redis.execute(CLAIM_AND_REPLACE, List.of(valueKey, claimKey),
                claimValue, replacement, String.valueOf(Math.max(1, ttl.toMillis())));
        return Long.valueOf(1L).equals(result);
    }

    /**
 * Reads and deletes the value under the key, atomically.
 *
 * @param key the Redis key
 * @return the stored value, or an empty {@code Optional} when it is gone
 */
    @Override
    public Optional<String> consume(String key) {
        return Optional.ofNullable(redis.opsForValue().getAndDelete(key));
    }

    /**
 * Reads the value under the key without deleting it.
 *
 * @param key the Redis key
 * @return the stored value, or an empty {@code Optional} when it is absent
 */
    @Override
    public Optional<String> find(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key));
    }

    /**
     * Replaces the value only while it is unchanged, keeping its TTL.
     *
     * @param key the Redis key
     * @param expected the value the caller read
     * @param value the new value
     * @return whether the value was replaced
     */
    @SuppressWarnings("PMD.CommentSize") // Three @param entries push past the cap.
    @Override
    public boolean replaceIfUnchanged(String key, String expected, String value) {
        Long replaced = redis.execute(REPLACE_IF_UNCHANGED, List.of(key), expected, value);
        return replaced != null && replaced == 1L;
    }

    /**
     * Verifies the second factor of the given user.
     *
     * @param userId the user proving the second factor
     * @param code the code supplied by the user
     */
    @Override
    public void verifySecondFactor(UUID userId, String code) {
        secondFactor.verify(userId, code);
    }

    /**
 * Deletes all sessions of the given user.
 *
 * @param userId the user whose sessions are deleted
 */
    @Override
    public void deleteSession(UUID userId) {
        tokens.findSessions(userId).stream()
                .map(TokenStore.SessionData::familyId)
                .filter(familyId -> familyId != null && !familyId.isBlank())
                .distinct()
                .forEach(tokens::revokeFamily);
        tokens.deleteSession(userId);
    }

    /** Issues a short person token and Redis session for one support grant.
     * @param request platform identity, granted organization and bounded session data
     * @return the signed access token
     */
    @Override
    public String issueSupportSession(EphemeralTokenService.SupportSessionRequest request) {
        Instant now = Instant.now();
        TokenClaims claims = TokenClaims.forPerson(request.userId(), request.roles(), request.sessionId().toString(),
                request.accountStatus(), request.passwordChangeRequired(), request.onboardingPending(),
                request.organizationId()).withSupport().build();
        TokenService.IssuedPersonToken issued = tokenService.signPersonTokenWithin(claims, request.lifetime());
        ClientContext context = request.context();
        tokens.saveSession(request.userId(), new TokenStore.SessionData(request.sessionId().toString(), null,
                context == null ? null : context.userAgent(), context == null ? null : context.ipAddress(),
                null, null, now, now), issued.lifetime());
        return issued.accessToken();
    }

    /** Calculates the access-token cap for one support grant.
     * @param maximumLifetime remaining grant lifetime
     * @return the shorter of the grant lifetime and access-token TTL
     */
    @Override
    public Duration supportSessionLifetime(Duration maximumLifetime) {
        return tokenService.supportSessionLifetime(maximumLifetime);
    }

    /** Deletes one authentication session. */
    @Override
    public void deleteSession(UUID userId, String sessionId) {
        tokens.deleteSession(userId, sessionId);
    }

    /** {@inheritDoc} */
    @Override
    public void revokeSessionAndFamily(UUID userId, String sessionId) {
        tokens.revokeSessionAndFamily(userId, sessionId);
    }

    /**
 * Progressive-lockout rate limit, delegated to TokenStore.
 * @param bucket the counter namespace
 * @param key the value being limited
 * @param window the counting window
 * @param max attempts allowed within {@code window} before locking
 * @return empty when allowed, or the lock's remaining time
 */
    @Override
    public Optional<Duration> checkRateLimit(String bucket, String key, Duration window, int max) {
        return tokens.checkRateLimit(bucket, key, window, max, false);
    }

    /**
 * Atomically increments a counter, applying its TTL on first increment.
 *
 * @param key the counter key
 * @param ttl the time-to-live applied when the counter is created
 * @return the counter value AFTER this increment
 */
    @Override
    public long increment(String key, Duration ttl) {
        Long value = redis.execute(INCR_WITH_TTL, List.of(key), String.valueOf(ttl.toSeconds()));
        if (value == null) {
            throw new IllegalStateException("INCR returned no value for " + key);
        }
        return value;
    }

    /**
     * Atomically decrements an existing positive counter, keeping its TTL.
     *
     * @param key the counter key
     * @return the value after decrement, or -1 when nothing was decremented
     */
    @Override
    public long decrement(String key) {
        Long value = redis.execute(DECR_IF_POSITIVE, List.of(key));
        if (value == null) {
            throw new IllegalStateException("DECR returned no value for " + key);
        }
        return value;
    }

    /**
     * Deletes a value, if present.
     *
     * @param key the storage key
     */
    @Override
    public void delete(String key) {
        redis.delete(key);
    }

    /**
 * Adds a member to a set and (re)applies the set's TTL.
 *
 * @param key the set key
 * @param member the member to add
 * @param ttl the time-to-live to apply to the set
 */
    @Override
    public void addToSet(String key, String member, Duration ttl) {
        redis.opsForSet().add(key, member);
        redis.expire(key, ttl);
    }

    /**
 * Reads the members of a set.
 *
 * @param key the set key
 * @return the members, never {@code null}
 */
    @Override
    public Set<String> members(String key) {
        Set<String> members = redis.opsForSet().members(key);
        return members == null ? Set.of() : members;
    }

    /**
 * Removes a member from a set, if present.
 *
 * @param key the set key
 * @param member the member to remove
 */
    @Override
    public void removeFromSet(String key, String member) {
        redis.opsForSet().remove(key, member);
    }

    /**
 * Generates a code without resetting its attempt counter.
 *
 * @param key the Redis key the code is stored under
 * @param ttl how long the code stays valid
 * @return the generated code
 */
    @Override
    public String generateOneTimeCode(String key, Duration ttl) {
        return otp.generate(key, ttl);
    }

    /**
 * Verifies and consumes a code through the shared OTP engine.
 *
 * @param key the Redis key the code was stored under
 * @param code the code supplied by the caller
 */
    @Override
    public void verifyOneTimeCode(String key, String code) {
        otp.verify(key, code);
    }
}
