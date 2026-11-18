package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenExchangeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AgentPersonalAccessTokenRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle.Bucket;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AgentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.AgentScopes;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.AgentProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Creates, lists, revokes and exchanges agent personal access tokens (PATs). A PAT is the
 * long-lived secret a professor hands to an agent; the exchange trades it for a short
 * {@code type=agent} JWT whose liveness the gateway checks in Redis on every call.
 *
 * <p>The secret and the JWT are never logged, audited or placed in an exception.
 */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.TooManyMethods", "PMD.CouplingBetweenObjects", "PMD.GodClass"})
public class AgentTokenService implements AgentTokenRevoker {

    /** Prefix of every secret. */
    public static final String PREFIX = "tpi_agent_";

    /** What a well-formed secret looks like: the prefix and 32 random bytes in base64url. */
    private static final Pattern FORMAT = Pattern.compile("^tpi_agent_[A-Za-z0-9_-]{43}$");

    /** Random bytes in a secret. */
    private static final int SECRET_BYTES = 32;

    /** A JWT shorter than this would be written to Redis with a zero expiry. */
    private static final long MIN_TTL_SECONDS = 1;

    /** Shortest token lifetime a request may ask for, in days. */
    private static final int MIN_DAYS = 1;

    /** Characters of the secret kept as a recognisable hint. */
    private static final int HINT_LENGTH = 4;

    /** {@code last_used_at} is refreshed at most this often. */
    private static final Duration LAST_USED_RESOLUTION = Duration.ofMinutes(1);

    /** Wire name of the name in an error item. */
    private static final String FIELD_NAME = "name";

    /** Wire name of the scopes in an error item. */
    private static final String FIELD_SCOPES = "scopes";

    /** Wire name of the lifetime in an error item. */
    private static final String FIELD_EXPIRES_IN_DAYS = "expires_in_days";

    /** Wire name of the code in an error item. */
    private static final String FIELD_CODE = "code";

    /** Where operational failures are reported, with no secret in them. */
    private static final Logger LOG = LoggerFactory.getLogger(AgentTokenService.class);

    /** Source of the secrets. */
    private final SecureRandom random = new SecureRandom();

    /** Token storage. */
    private final AgentPersonalAccessTokenRepository tokens;

    /** The only door to the account data. */
    private final CredentialService credentials;

    /** Second factor of the owner. */
    private final TotpService totp;

    /** Failure budget shared with the TOTP management operations. */
    private final TotpThrottle totpThrottle;

    /** Creation and exchange limits. */
    private final AgentTokenThrottle throttle;

    /** Liveness markers read by the gateway. */
    private final AgentRevocationStore revocations;

    /** RS256 issuer. */
    private final TokenService signer;

    /** Lifetime of the issued JWT. */
    private final JwtProperties jwt;

    /** Creation rules. */
    private final AgentProperties properties;

    /** Evidence writer. */
    private final AgentTokenAudit audit;

    /** UTC clock. */
    private final Clock clock;

    /** Commits evidence on its own, so a refusal can still be audited. */
    private final TransactionTemplate transaction;

    /**
     * Creates the service.
     *
     * @param repository token storage
     * @param credentialService door to the account data
     * @param totpService second factor
     * @param totpManageThrottle failure budget of signed-in sensitive operations
     * @param agentThrottle creation and exchange limits
     * @param revocationStore Redis liveness markers
     * @param tokenService RS256 issuer
     * @param jwtProperties issuer and lifetimes
     * @param agentProperties creation rules
     * @param tokenAudit evidence writer
     * @param systemClock UTC clock
     * @param manager SQL transactions
     */
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public AgentTokenService(AgentPersonalAccessTokenRepository repository, CredentialService credentialService,
                             TotpService totpService, TotpThrottle totpManageThrottle,
                             AgentTokenThrottle agentThrottle, AgentRevocationStore revocationStore,
                             TokenService tokenService, JwtProperties jwtProperties,
                             AgentProperties agentProperties, AgentTokenAudit tokenAudit,
                             @Qualifier("auditClock") Clock systemClock, PlatformTransactionManager manager) {
        this.tokens = repository;
        this.credentials = credentialService;
        this.totp = totpService;
        this.totpThrottle = totpManageThrottle;
        this.throttle = agentThrottle;
        this.revocations = revocationStore;
        this.signer = tokenService;
        this.jwt = jwtProperties;
        this.properties = agentProperties;
        this.audit = tokenAudit;
        this.clock = systemClock;
        this.transaction = new TransactionTemplate(manager);
    }

    /**
     * Creates a token after the owner proves who they are again. The step-up runs in this
     * order so no check that can reject comes after the one that consumes a code: shape of the
     * request, attempt budgets, password, eligibility, token limit, then the second factor.
     *
     * @param userId the signed-in owner
     * @param request the request, with the password and the second factor
     * @return the token and its secret, shown once
     */
    public AgentTokenCreateResponse create(UUID userId, AgentTokenCreateRequest request) {
        String name = validName(request.name());
        SortedSet<String> scopes = validScopes(request.scopes());
        int days = validDays(request.expiresInDays());
        boolean secondFactorRequired = totp.isActive(userId);
        if (secondFactorRequired && request.code() == null) {
            throw ApiException.required("A code from the authenticator app or a recovery code is required.",
                    FIELD_CODE);
        }
        totpThrottle.check(userId, Bucket.MANAGE);
        throttle.checkCreate(userId);
        if (!credentials.verifyPasswordOf(userId, request.currentPassword())) {
            throw ApiException.invalidPassword();
        }
        CredentialService.TokenData account = eligibleAccount(userId);
        Instant now = clock.instant();
        if (tokens.countActive(userId, now) >= properties.maxActiveTokens()) {
            throw ApiException.conflict("The maximum number of active agent tokens was reached.");
        }
        if (secondFactorRequired) {
            totp.verifySecondFactor(userId, request.code());
        }
        totpThrottle.clear(userId, Bucket.MANAGE);

        String secret = newSecret();
        AgentPersonalAccessToken token = AgentPersonalAccessToken.create(userId, account.organizationId(),
                request.clientId(), name, TokenHashing.sha256Base64Url(secret),
                secret.substring(secret.length() - HINT_LENGTH), scopes, now, now.plus(Duration.ofDays(days)));
        transaction.executeWithoutResult(status -> {
            tokens.save(token);
            audit.created(token, now);
        });
        return new AgentTokenCreateResponse(token.getId(), secret, token.getClientId(), token.getName(),
                List.copyOf(token.getScopes()), token.getCreatedAt(), token.getExpiresAt());
    }

    /**
     * Lists the owner's tokens in the owner's organization, newest first.
     *
     * @param userId the signed-in owner
     * @return one row per token, without secret or hash
     */
    public List<AgentTokenSummaryResponse> list(UUID userId) {
        UUID organizationId = credentials.tokenData(userId).organizationId();
        if (organizationId == null) {
            throw ApiException.agentAccountIneligible();
        }
        Instant now = clock.instant();
        return tokens.findByOrganizationIdAndProfessorIdOrderByCreatedAtDesc(organizationId, userId).stream()
                .map(token -> AgentTokenSummaryResponse.of(token, now)).toList();
    }

    /**
     * Revokes one of the owner's tokens. The row is committed first, so no new exchange can
     * succeed; then the liveness marker goes. Repeating the call is safe and removes the marker
     * again, which heals a previous Redis failure.
     *
     * @param userId the signed-in owner
     * @param patId the token to revoke
     * @throws ApiException 404 for a token that is not the owner's, 503 when Redis cannot be reached
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void revoke(UUID userId, UUID patId) {
        AgentPersonalAccessToken found = tokens.findById(patId)
                .filter(token -> token.getProfessorId().equals(userId))
                .orElseThrow(ApiException::routeNotFound);
        transaction.executeWithoutResult(status -> {
            AgentPersonalAccessToken token = tokens.findById(found.getId()).orElseThrow(ApiException::routeNotFound);
            Instant now = clock.instant();
            if (token.revoke(now, userId, Reason.USER)) {
                tokens.save(token);
            }
            audit.revoked(token, userId, Reason.USER, now);
        });
        try {
            revocations.revoke(patId);
        } catch (RuntimeException exception) {
            throw ApiException.storageUnavailable();
        }
    }

    /** {@inheritDoc} */
    @Override
    public void revokeAllForUser(UUID userId, Reason reason) {
        revokeAll(tokens.findUnrevokedByProfessor(userId), reason);
    }

    /** {@inheritDoc} */
    @Override
    public void revokeAllForOrganization(UUID organizationId, Reason reason) {
        revokeAll(tokens.findUnrevokedByOrganization(organizationId), reason);
    }

    /**
     * Trades a secret for a short-lived agent JWT.
     *
     * <p>Every refusal that concerns an existing token answers with the same 401, whatever the
     * cause; the cause goes to the audit trail only. A Redis failure answers 503 and issues
     * nothing.
     *
     * @param secret the presented secret
     * @return the JWT and its metadata
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    public AgentTokenExchangeResponse exchange(String secret) {
        if (secret == null || !FORMAT.matcher(secret).matches()) {
            LOG.warn("AGENT_EXCHANGE_REJECTED reason=malformed");
            throw ApiException.agentTokenInvalid();
        }
        String hash = TokenHashing.sha256Base64Url(secret);
        AgentPersonalAccessToken token = tokens.findByTokenHash(hash).orElse(null);
        if (token == null) {
            // Not counted per token: an unknown secret has no budget of its own (it would let anyone
            // grow Redis with made-up keys). Unknown secrets are bounded by the gateway's per-IP limit.
            LOG.warn("AGENT_EXCHANGE_REJECTED reason=unknown");
            throw ApiException.agentTokenInvalid();
        }
        throttle.checkExchange(hash);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        String refusal = refusalReason(token, now);
        if (refusal != null) {
            throw reject(token, refusal);
        }
        Instant expiresAt = earlier(now.plus(jwt.agentTtl()), token.getExpiresAt().truncatedTo(ChronoUnit.SECONDS));
        long ttlSeconds = Duration.between(now, expiresAt).getSeconds();
        if (ttlSeconds < MIN_TTL_SECONDS) {
            throw reject(token, "expired");
        }
        try {
            revocations.authorize(token.getId(), expiresAt.getEpochSecond(), ttlSeconds);
        } catch (RuntimeException exception) {
            throw ApiException.storageUnavailable();
        }
        if (tokens.isRevoked(token.getId())) {
            // A revocation committed between the checks above and the marker write: take the marker back.
            try {
                revocations.revoke(token.getId());
            } catch (RuntimeException exception) {
                LOG.error("AGENT_PAT_MARKER_NOT_REMOVED pat={}", token.getId());
            }
            throw reject(token, "revoked");
        }
        TokenClaims claims = TokenClaims.forAgent(token.getProfessorId(), token.getOrganizationId(), token.getId(),
                token.getClientId(), token.getScopes(), AccountStatus.ACTIVE, now, expiresAt).build();
        String jwtValue = signer.signAgentToken(claims);
        tokens.touchLastUsed(token.getId(), now, now.minus(LAST_USED_RESOLUTION));
        transaction.executeWithoutResult(status -> audit.exchanged(token, claims.jti(), now));
        return new AgentTokenExchangeResponse(jwtValue, "Bearer", expiresAt, claims.jti(), token.getId(),
                claims.serializedScope());
    }

    // The category of the first rule the token breaks, or null when it can be exchanged.
    private String refusalReason(AgentPersonalAccessToken token, Instant now) {
        if (token.getRevokedAt() != null) {
            return "revoked";
        }
        if (!token.getExpiresAt().isAfter(now)) {
            return "expired";
        }
        CredentialService.TokenData account;
        try {
            account = credentials.tokenData(token.getProfessorId());
        } catch (ApiException missing) {
            return "account-missing";
        }
        if (!isEligible(account)) {
            return "account-ineligible";
        }
        if (!token.getOrganizationId().equals(account.organizationId())) {
            return "organization-changed";
        }
        if (!credentials.isOrganizationActive(token.getOrganizationId())) {
            return "organization-suspended";
        }
        return null;
    }

    private ApiException reject(AgentPersonalAccessToken token, String reason) {
        LOG.warn("AGENT_EXCHANGE_REJECTED reason={} pat={}", reason, token.getId());
        transaction.executeWithoutResult(status -> audit.exchangeRejected(token, reason, clock.instant()));
        return ApiException.agentTokenInvalid();
    }

    // Revokes in the caller's transaction and drops the markers once it commits: removing a marker
    // before the row is durable would let a concurrent exchange write it back.
    private void revokeAll(List<AgentPersonalAccessToken> live, Reason reason) {
        if (live.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (AgentPersonalAccessToken token : live) {
            if (token.revoke(now, null, reason)) {
                tokens.save(token);
                audit.revoked(token, null, reason, now);
            }
        }
        List<UUID> ids = live.stream().map(AgentPersonalAccessToken::getId).toList();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dropMarkers(ids);
                }
            });
        } else {
            dropMarkers(ids);
        }
    }

    private void dropMarkers(List<UUID> ids) {
        for (UUID id : ids) {
            try {
                revocations.revoke(id);
            } catch (RuntimeException exception) {
                // The row is already revoked, so no new JWT can be issued; a live one ends within its lifetime.
                LOG.error("AGENT_PAT_MARKER_NOT_REMOVED pat={}", id);
            }
        }
    }

    private CredentialService.TokenData eligibleAccount(UUID userId) {
        CredentialService.TokenData account = credentials.tokenData(userId);
        if (!isEligible(account) || !credentials.isOrganizationActive(account.organizationId())) {
            throw ApiException.agentAccountIneligible();
        }
        return account;
    }

    // Only a plain, ACTIVE, onboarded PROFESSOR with an organization: with permissions resolved per
    // user downstream, a fixed PROFESSOR role in the JWT would not narrow anything for anyone else.
    private static boolean isEligible(CredentialService.TokenData account) {
        return account.organizationId() != null
                && account.accountStatus() == AccountStatus.ACTIVE
                && !account.mustChangePassword()
                && !account.firstLogin()
                && account.roles().size() == 1
                && account.roles().get(0) == Role.PROFESSOR;
    }

    private String validName(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty()) {
            throw ApiException.required("A name is required.", FIELD_NAME);
        }
        if (name.length() > AgentPersonalAccessToken.NAME_LENGTH) {
            throw ApiException.tooLong("The name is too long.", FIELD_NAME,
                    AgentPersonalAccessToken.NAME_LENGTH, ApiException.UNIT_CHARACTERS);
        }
        if (name.indexOf('<') >= 0 || name.indexOf('>') >= 0) {
            throw ApiException.containsHtml("The name must not contain HTML.", FIELD_NAME);
        }
        return name;
    }

    private SortedSet<String> validScopes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw ApiException.required("At least one scope is required.", FIELD_SCOPES);
        }
        Set<String> given = Set.copyOf(requested);
        if (!AgentScopes.ALL.containsAll(given)) {
            throw ApiException.invalidValue("One or more requested scopes are not agent scopes.", FIELD_SCOPES,
                    AgentScopes.ALL);
        }
        if (given.contains(AgentScopes.RUBRIC_WRITE) && !properties.rubricWriteEnabled()) {
            throw ApiException.invalidValue("The requested scope is not enabled.", FIELD_SCOPES,
                    Set.of(AgentScopes.READ, AgentScopes.DRAFT));
        }
        return AgentScopes.sorted(given);
    }

    private int validDays(Integer requested) {
        if (requested == null) {
            return properties.defaultExpiresInDays();
        }
        if (requested < MIN_DAYS || requested > properties.maxExpiresInDays()) {
            throw ApiException.outOfRange("The lifetime is out of range.", FIELD_EXPIRES_IN_DAYS, MIN_DAYS,
                    properties.maxExpiresInDays());
        }
        return requested;
    }

    private String newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }
}
