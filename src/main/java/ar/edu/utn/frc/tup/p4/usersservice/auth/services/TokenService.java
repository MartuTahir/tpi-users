package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.crypto.RSASSASigner;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import com.nimbusds.jwt.SignedJWT;

/** Signs compact RS256 tokens with the active mounted key. */
@Service
@SuppressWarnings("PMD.CommentSize") // Required token-claim tags exceed PMD's line cap.
public class TokenService {

    /** JWT claim that carries the organization identifier. */
    private static final String ORGANIZATION_ID_CLAIM = "org_id";

    /** Provider of the active signing key. */
    private final SigningKeyProvider keys;

    /** Token lifetimes and issuer. */
    private final JwtProperties properties;

    /** Verified identity carried by a refresh token.
     *
     * @param userId account identifier
     * @param organizationId organization identifier, or null for platform accounts
     * @param sessionId active session identifier
     * @param jti refresh token identifier
     */
    public record RefreshIdentity(UUID userId, UUID organizationId, String sessionId, String jti) { }

    /** Verified OAuth state linking one account, organization and provider.
     *
     * @param userId account identifier
     * @param organizationId organization identifier, or null for platform accounts
     * @param provider identity provider
     * @param jti one-time state identifier
     */
    public record ProviderState(UUID userId, UUID organizationId, String provider, String jti) { }

    /**
     * Creates the service with the key provider and the JWT configuration.
     *
     * @param keyProvider the provider of the active signing key
     * @param jwtProperties the JWT configuration
     */
    public TokenService(SigningKeyProvider keyProvider, JwtProperties jwtProperties) {
        this.keys = keyProvider;
        this.properties = jwtProperties;
    }

    /**
     * Signs an access token for a person.
     *
     * @param claims the claims to sign
     * @return the compact RS256 token
     */
    public String signPersonToken(TokenClaims claims) {
        return sign(claims, properties.accessTtl(), false);
    }

    /** Person token with its effective lifetime after applying the access-token cap.
     * @param accessToken signed access token
     * @param lifetime effective token lifetime
     */
    public record IssuedPersonToken(String accessToken, Duration lifetime) { }

    /** Signs a person access token capped at both the caller's limit and configured access TTL.
     * @param claims claims to sign
     * @param maximumLifetime maximum lifetime allowed by the caller
     * @return signed token and its effective lifetime
     */
    public IssuedPersonToken signPersonTokenWithin(TokenClaims claims, Duration maximumLifetime) {
        Duration lifetime = supportSessionLifetime(maximumLifetime);
        return new IssuedPersonToken(sign(claims, lifetime, false), lifetime);
    }

    /** Returns the effective support-token lifetime after applying the access-token cap.
     * @param maximumLifetime remaining grant lifetime
     * @return the shorter of the grant lifetime and access-token TTL
     */
    public Duration supportSessionLifetime(Duration maximumLifetime) {
        if (maximumLifetime == null || maximumLifetime.isZero() || maximumLifetime.isNegative()) {
            throw new IllegalArgumentException("Person token lifetime must be positive.");
        }
        return maximumLifetime.compareTo(properties.accessTtl()) < 0
                ? maximumLifetime : properties.accessTtl();
    }

    /**
     * Signs a service token.
     *
     * @param claims the claims to sign
     * @return the compact RS256 token
     */
    public String signServiceToken(TokenClaims claims) {
        return sign(claims, properties.serviceTtl(), false);
    }

    /** Signs the longer lived credential used only by the refresh endpoint.
     *
     * @param claims the claim set to sign
     * @return the compact signed refresh token
     */
    public String signRefreshToken(TokenClaims claims) {
        return sign(claims, properties.refreshTtl(), false);
    }

    /** Verifies a refresh JWT before using its id to access Redis state.
     *
     * @param compact the compact token to verify
     * @return the verified account, organization, session and token identifiers
     */
    public RefreshIdentity verifyRefreshToken(String compact) {
        try {
            SignedJWT jwt = SignedJWT.parse(compact);
            var key = keys.publicJwks().getKeyByKeyId(jwt.getHeader().getKeyID());
            if (!(key instanceof com.nimbusds.jose.jwk.RSAKey rsa)
                    || !jwt.verify(new RSASSAVerifier(rsa.toRSAPublicKey()))) {
                throw ApiException.sessionClosed();
            }
            var claims = jwt.getJWTClaimsSet();
            if (!properties.issuer().equals(claims.getIssuer())
                    || !"refresh".equals(claims.getStringClaim("type"))
                    || claims.getExpirationTime() == null
                    || !claims.getExpirationTime().toInstant().isAfter(Instant.now())) {
                throw ApiException.sessionClosed();
            }
            UUID userId = UUID.fromString(claims.getSubject());
            UUID organizationId = claims.getStringClaim(ORGANIZATION_ID_CLAIM) == null
                    ? null : UUID.fromString(claims.getStringClaim(ORGANIZATION_ID_CLAIM));
            String sessionId = claims.getStringClaim("sid");
            String jti = claims.getJWTID();
            UUID.fromString(sessionId);
            UUID.fromString(jti);
            return new RefreshIdentity(userId, organizationId, sessionId, jti);
        } catch (Exception exception) {
            ApiException error = ApiException.sessionClosed();
            error.initCause(exception);
            throw error;
        }
    }

    /** Signs a short-lived OAuth state for a provider-link flow.
     *
     * @param userId account identifier that owns the provider link
     * @param organizationId organization scope, or null for platform accounts
     * @param provider identity provider name
     * @param lifetime state-token lifetime
     * @return the compact signed state
     */
    public String issueProviderState(UUID userId, UUID organizationId, String provider, Duration lifetime) {
        try {
            var signingKey = keys.signingKey();
            Instant now = Instant.now();
            var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                    .issuer(properties.issuer())
                    .subject(userId.toString())
                    .claim("type", "provider-link-state")
                    .claim("provider", provider)
                    .jwtID(UUID.randomUUID().toString())
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plus(lifetime)));
            if (organizationId != null) {
                claims.claim(ORGANIZATION_ID_CLAIM, organizationId.toString());
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(signingKey.getKeyID()).build(), claims.build());
            jwt.sign(new RSASSASigner(signingKey.toPrivateKey()));
            return jwt.serialize();
        } catch (Exception exception) {
            throw new IllegalStateException("Could not sign provider state", exception);
        }
    }

    /** Verifies the signature and claims of an OAuth provider state.
     *
     * @param compact the compact token to verify
     * @return the verified account, organization, provider and state identifiers
     */
    public ProviderState verifyProviderState(String compact) {
        try {
            SignedJWT jwt = SignedJWT.parse(compact);
            var key = keys.publicJwks().getKeyByKeyId(jwt.getHeader().getKeyID());
            if (!(key instanceof com.nimbusds.jose.jwk.RSAKey rsa)
                    || !jwt.verify(new RSASSAVerifier(rsa.toRSAPublicKey()))) {
                throw ApiException.invalidLinkState();
            }
            var claims = jwt.getJWTClaimsSet();
            if (!properties.issuer().equals(claims.getIssuer())
                    || !"provider-link-state".equals(claims.getStringClaim("type"))
                    || claims.getExpirationTime() == null
                    || !claims.getExpirationTime().toInstant().isAfter(Instant.now())) {
                throw ApiException.invalidLinkState();
            }
            String organizationClaim = claims.getStringClaim(ORGANIZATION_ID_CLAIM);
            return new ProviderState(UUID.fromString(claims.getSubject()),
                    organizationClaim == null ? null : UUID.fromString(organizationClaim),
                    claims.getStringClaim("provider"), claims.getJWTID());
        } catch (Exception exception) {
            ApiException error = ApiException.invalidLinkState();
            error.initCause(exception);
            throw error;
        }
    }

    /**
     * Signs an assessment token with its caller-provided expiration.
     *
     * @param claims the assessment claims to sign
     * @return the compact RS256 token
     */
    public String signAssessmentToken(TokenClaims claims) {
        return sign(claims, Duration.ZERO, true);
    }

    /**
     * Signs an agent token with the exact expiration its claims carry.
     *
     * @param claims the agent claims to sign
     * @return the compact RS256 token
     */
    public String signAgentToken(TokenClaims claims) {
        return sign(claims, Duration.ZERO, true);
    }

    private String sign(TokenClaims claims, Duration lifetime, boolean assessment) {
        try {
            var signingKey = keys.signingKey();
            JWSHeader.Builder headerBuilder = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(signingKey.getKeyID());
            if (assessment) {
                headerBuilder.type(JOSEObjectType.JWT);
            }
            JWSHeader header = headerBuilder.build();
            SignedJWT jwt = new SignedJWT(
                    header,
                    claims.toClaimsSet(properties.issuer(), lifetime));
            jwt.sign(new RSASSASigner(signingKey.toPrivateKey()));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not sign JWT", exception);
        }
    }
}
