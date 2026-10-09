package ar.edu.utn.frc.tup.p4.usersservice.shared.google;

import ar.edu.utn.frc.tup.p4.usersservice.config.GoogleProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Verifies Google ID tokens with the JWK support of the Nimbus dependency the
 * service already has. The signature is checked against Google's published
 * keys; the audience has to be this application's client id. A hand-written
 * address never gets here: only a verified token does.
 */
@Component
public final class NimbusGoogleIdentityVerifier implements GoogleIdentityVerifier {

    /** The two spellings Google uses for the issuer. */
    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");
    /** Allowed difference between Google's clock and ours. */
    private static final Duration SKEW = Duration.ofSeconds(60);

    /** The client id the token has to be issued for. Empty when not configured. */
    private final String clientId;
    /** Google's signing keys, fetched lazily and cached by the supplier. */
    private final Supplier<JWKSource<SecurityContext>> keys;
    /** Source of the current time. */
    private final Clock clock;

    /**
     * @param properties the Google settings, including the client id
     */
    @Autowired
    public NimbusGoogleIdentityVerifier(GoogleProperties properties) {
        this(properties.clientId(), new GoogleSigningKeys(), Clock.systemUTC());
    }

    /**
     * Test seam: injects the keys and the clock.
     *
     * @param configuredClientId the client id the token has to be issued for
     * @param signingKeys        supplier of the keys the signature is checked against
     * @param currentClock       source of the current time
     */
    NimbusGoogleIdentityVerifier(String configuredClientId, Supplier<JWKSource<SecurityContext>> signingKeys,
                                 Clock currentClock) {
        this.clientId = configuredClientId == null ? "" : configuredClientId.trim();
        this.keys = signingKeys;
        this.clock = currentClock;
    }

    @Override
    public GoogleIdentity verify(String credential) {
        if (clientId.isEmpty()) {
            throw ApiException.googleUnavailable();
        }
        if (credential == null || credential.isBlank() || credential.length() > MAX_CREDENTIAL_LENGTH) {
            throw ApiException.invalidGoogleCredential();
        }
        JWTClaimsSet claims = verifiedClaims(credential.trim());
        try {
            return identityOf(claims);
        } catch (ParseException malformed) {
            throw invalid(malformed);
        }
    }

    // The rate-limit branch answers like a rejected token, but must be caught
    // before KeySourceException, its superclass, which means "Google is down".
    @SuppressWarnings("PMD.IdenticalCatchBranches")
    private JWTClaimsSet verifiedClaims(String credential) {
        // A token that cannot even be read never reaches the network.
        JWT parsed;
        try {
            parsed = JWTParser.parse(credential);
        } catch (ParseException malformed) {
            throw invalid(malformed);
        }
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, signingKeys()));
        // The expiry, issuer and audience are checked below against our own clock.
        processor.setJWTClaimsSetVerifier((claims, context) -> { });
        try {
            return processor.process(parsed, null);
        } catch (RateLimitReachedException tooFast) {
            // An unknown key id asks for fresh keys at most once in a while and
            // Nimbus refuses the rest. That is not an outage: a 503 would let a
            // forged token trip the gateway's circuit breaker.
            throw invalid(tooFast);
        } catch (KeySourceException unreachable) {
            throw unavailable(unreachable);
        } catch (BadJOSEException | JOSEException rejected) {
            throw invalid(rejected);
        }
    }

    private JWKSource<SecurityContext> signingKeys() {
        try {
            return keys.get();
        } catch (IllegalStateException discoveryFailed) {
            throw unavailable(discoveryFailed);
        }
    }

    private GoogleIdentity identityOf(JWTClaimsSet claims) throws ParseException {
        String issuer = claims.getIssuer();
        List<String> audience = claims.getAudience();
        Instant expiry = claims.getExpirationTime() == null ? null : claims.getExpirationTime().toInstant();
        if (issuer == null || !ISSUERS.contains(issuer) || audience == null || !audience.contains(clientId)
                || expiry == null || expiry.isBefore(clock.instant().minus(SKEW))) {
            throw invalid(null);
        }
        String subject = claims.getSubject();
        String email = claims.getStringClaim("email");
        if (subject == null || subject.isBlank() || email == null || email.isBlank() || !verified(claims)) {
            throw invalid(null);
        }
        return new GoogleIdentity(subject, email.trim().toLowerCase(Locale.ROOT), true);
    }

    // Google sends email_verified as a boolean, and sometimes as the string "true".
    private static boolean verified(JWTClaimsSet claims) {
        Object flag = claims.getClaim("email_verified");
        if (flag instanceof Boolean value) {
            return value;
        }
        return flag instanceof String text && "true".equalsIgnoreCase(text);
    }

    private static ApiException unavailable(Exception cause) {
        ApiException error = ApiException.googleUnavailable();
        error.initCause(cause);
        return error;
    }

    private static ApiException invalid(Exception cause) {
        ApiException error = ApiException.invalidGoogleCredential();
        if (cause != null) {
            error.initCause(cause);
        }
        return error;
    }
}
