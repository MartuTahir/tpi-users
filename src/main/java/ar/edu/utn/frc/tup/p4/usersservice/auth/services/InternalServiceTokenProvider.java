package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Signs this service's outbound service tokens with its own key. Every other
 * micro requests one over client_credentials; the issuer asking itself over
 * HTTP would need a seeded secret for itself and a registry entry the platform
 * block does not support, for a token the gateway cannot tell apart.
 */
@Service
public class InternalServiceTokenProvider implements ServiceTokenProvider {

    /** Renew this long before expiry so a token never expires in flight. */
    private static final Duration EXPIRY_SKEW = Duration.ofSeconds(30);

    /** Signs the token. */
    private final TokenService tokens;

    /** Service token lifetime. */
    private final Duration ttl;

    /** This service's id, sent as the token subject. */
    private final String serviceId;

    /** Upper bound on cached tokens when none is given. */
    private static final int DEFAULT_MAX_ENTRIES = 256;

    /** Marks the organization slot of the cache key for a token with no organization. */
    private static final String NO_ORGANIZATION = "-";

    /** One token per (audience, organization, scopes) until close to its expiry. */
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();

    /** Most tokens kept at once; past it a fresh token is signed and not cached. */
    private final int maxEntries;

    /**
     * Creates the provider.
     *
     * @param tokenService signs the token
     * @param jwtProperties supplies the service token lifetime
     * @param applicationName this service's id
     */
    @Autowired
    public InternalServiceTokenProvider(TokenService tokenService, JwtProperties jwtProperties,
                                        @Value("${spring.application.name}") String applicationName) {
        this(tokenService, jwtProperties, applicationName, DEFAULT_MAX_ENTRIES);
    }

    /**
     * Creates the provider with an explicit cache bound.
     *
     * @param tokenService signs the token
     * @param jwtProperties supplies the service token lifetime
     * @param applicationName this service's id
     * @param cacheLimit most tokens kept in the cache at once
     */
    public InternalServiceTokenProvider(TokenService tokenService, JwtProperties jwtProperties,
                                        String applicationName, int cacheLimit) {
        this.tokens = tokenService;
        this.ttl = jwtProperties.serviceTtl();
        this.serviceId = applicationName;
        this.maxEntries = cacheLimit;
    }

    /**
     * {@inheritDoc} Overrides must keep one token per audience: the gateway
     * rejects a token reused for another audience with a 403.
     */
    @Override
    public String tokenFor(String audience, Set<String> scopes) {
        return cachedToken(audience, scopes, null);
    }

    /**
     * {@inheritDoc} The organization is part of the cache key, so a token
     * signed for one organization is never handed out for another.
     */
    @Override
    public String tokenFor(String audience, Set<String> scopes, UUID organizationId) {
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId is required for an organization-scoped service token");
        }
        return cachedToken(audience, scopes, organizationId);
    }

    /** Number of tokens currently cached.
     * @return the cache size
     */
    public int cachedTokens() {
        return cache.size();
    }

    private synchronized String cachedToken(String audience, Set<String> scopes, UUID organizationId) {
        String key = audience + ' ' + (organizationId == null ? NO_ORGANIZATION : organizationId) + ' '
                + String.join(" ", new TreeSet<>(scopes));
        CachedToken cached = cache.get(key);
        if (cached != null && cached.isFresh()) {
            return cached.token();
        }
        TokenClaims.Builder claims = TokenClaims.forService(serviceId, audience, scopes);
        if (organizationId != null) {
            claims.withOrganizationId(organizationId);
        }
        CachedToken signed = new CachedToken(tokens.signServiceToken(claims.build()), Instant.now().plus(ttl));
        if (cache.size() >= maxEntries && !cache.containsKey(key)) {
            cache.values().removeIf(entry -> !entry.isFresh());
        }
        if (cache.size() < maxEntries || cache.containsKey(key)) {
            cache.put(key, signed);
        }
        return signed.token();
    }

    /**
     * A signed token and when it expires.
     *
     * @param token the compact signed token
     * @param expiresAt when the token expires
     */
    private record CachedToken(String token, Instant expiresAt) {

        boolean isFresh() {
            return Instant.now().plus(EXPIRY_SKEW).isBefore(expiresAt);
        }
    }
}
