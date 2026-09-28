package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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

    /** One token per (audience, scopes) until close to its expiry. */
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();

    /**
     * Creates the provider.
     *
     * @param tokenService signs the token
     * @param jwtProperties supplies the service token lifetime
     * @param applicationName this service's id
     */
    public InternalServiceTokenProvider(TokenService tokenService, JwtProperties jwtProperties,
                                        @Value("${spring.application.name}") String applicationName) {
        this.tokens = tokenService;
        this.ttl = jwtProperties.serviceTtl();
        this.serviceId = applicationName;
    }

    /**
     * {@inheritDoc} Overrides must keep one token per audience: the gateway
     * rejects a token reused for another audience with a 403.
     */
    @Override
    public String tokenFor(String audience, Set<String> scopes) {
        String key = audience + ' ' + String.join(" ", new TreeSet<>(scopes));
        return cache.compute(key, (k, cached) -> cached != null && cached.isFresh()
                ? cached
                : new CachedToken(
                        tokens.signServiceToken(TokenClaims.forService(serviceId, audience, scopes).build()),
                        Instant.now().plus(ttl)))
                .token();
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
