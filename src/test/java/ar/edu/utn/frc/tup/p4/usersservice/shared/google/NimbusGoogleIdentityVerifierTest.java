package ar.edu.utn.frc.tup.p4.usersservice.shared.google;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The token check never trusts a hand-written address: signature, expiry,
 * issuer, audience and the verified flag all have to hold. Google is never
 * called; the signing keys are generated here.
 */
class NimbusGoogleIdentityVerifierTest {

    private static final String CLIENT_ID = "test-client.apps.googleusercontent.com";
    private static final Instant NOW = Instant.parse("2026-10-08T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static RSAKey signing;
    private static RSAKey stranger;

    private final NimbusGoogleIdentityVerifier verifier = verifier(CLIENT_ID);

    @BeforeAll
    static void keys() throws JOSEException {
        signing = new RSAKeyGenerator(2048).keyID("google-key").generate();
        stranger = new RSAKeyGenerator(2048).keyID("google-key").generate();
    }

    @Test
    void aValidTokenGivesTheSubAndANormalizedAddress() throws Exception {
        GoogleIdentity identity = verifier.verify(token(claims().claim("email", "  Ana.Perez@Gmail.COM ")));

        assertThat(identity.subject()).isEqualTo("1234567890");
        assertThat(identity.email()).isEqualTo("ana.perez@gmail.com");
        assertThat(identity.emailVerified()).isTrue();
    }

    @Test
    void bothSpellingsOfTheIssuerAreAccepted() throws Exception {
        assertThat(verifier.verify(token(claims().issuer("accounts.google.com"))).subject()).isEqualTo("1234567890");
        assertThat(verifier.verify(token(claims().issuer("https://accounts.google.com"))).subject())
                .isEqualTo("1234567890");
    }

    @Test
    void theVerifiedFlagMayBeTheStringTrue() throws Exception {
        assertThat(verifier.verify(token(claims().claim("email_verified", "true"))).email()).isNotBlank();
    }

    @Test
    void aTokenSignedByAnotherKeyIsRejected() throws Exception {
        assertInvalid(sign(claims().build(), stranger));
    }

    @Test
    void anUnsignedOrSymmetricallySignedTokenIsRejected() throws Exception {
        assertInvalid(new PlainJWT(claims().build()).serialize());
        SignedJWT hs = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims().build());
        hs.sign(new MACSigner(new byte[32]));
        assertInvalid(hs.serialize());
    }

    @Test
    void anExpiredTokenIsRejectedButAFewSecondsOfClockSkewAreTolerated() throws Exception {
        assertInvalid(token(claims().expirationTime(Date.from(NOW.minusSeconds(300)))));
        assertThat(verifier.verify(token(claims().expirationTime(Date.from(NOW.minusSeconds(30))))).subject())
                .isEqualTo("1234567890");
    }

    @Test
    void aTokenWithoutExpiryIsRejected() throws Exception {
        assertInvalid(token(claims().expirationTime(null)));
    }

    @Test
    void aTokenForAnotherApplicationIsRejected() throws Exception {
        assertInvalid(token(claims().audience("someone-elses-client")));
    }

    @Test
    void aTokenFromAnotherIssuerIsRejected() throws Exception {
        assertInvalid(token(claims().issuer("https://evil.example.com")));
    }

    @Test
    void aTokenWithoutSubOrAddressIsRejected() throws Exception {
        assertInvalid(token(claims().subject(null)));
        assertInvalid(token(claims().claim("email", null)));
        assertInvalid(token(claims().claim("email", "   ")));
    }

    @Test
    void anAddressGoogleDoesNotMarkAsVerifiedIsRejected() throws Exception {
        assertInvalid(token(claims().claim("email_verified", false)));
        assertInvalid(token(claims().claim("email_verified", null)));
        assertInvalid(token(claims().claim("email_verified", "false")));
    }

    @Test
    void emptyOrOversizedInputIsRejected() {
        assertInvalid(null);
        assertInvalid("   ");
        assertInvalid("not.a.jwt");
        assertInvalid("a".repeat(GoogleIdentityVerifier.MAX_CREDENTIAL_LENGTH + 1));
    }

    @Test
    void withoutAClientIdTheAnswerIsUnavailableNotInvalid() throws Exception {
        NimbusGoogleIdentityVerifier unconfigured = verifier("");

        assertThatThrownBy(() -> unconfigured.verify(token(claims())))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.GOOGLE_UNAVAILABLE);
    }

    @Test
    void whenGoogleKeysCannotBeReachedTheAnswerIsUnavailable() throws Exception {
        JWKSource<SecurityContext> broken = (selector, context) -> {
            throw new KeySourceException("Google is down");
        };
        NimbusGoogleIdentityVerifier offline = new NimbusGoogleIdentityVerifier(CLIENT_ID, () -> broken, CLOCK);

        assertThatThrownBy(() -> offline.verify(token(claims())))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.GOOGLE_UNAVAILABLE);
    }

    @Test
    void aKeyIdGoogleDoesNotKnowIsAnInvalidTokenNotAnOutage() throws Exception {
        JWKSource<SecurityContext> limited = (selector, context) -> {
            throw new RateLimitReachedException();
        };
        NimbusGoogleIdentityVerifier limitedVerifier =
                new NimbusGoogleIdentityVerifier(CLIENT_ID, () -> limited, CLOCK);

        assertThatThrownBy(() -> limitedVerifier.verify(token(claims())))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo((URI) ErrorTypes.INVALID_GOOGLE_CREDENTIAL);
    }

    @Test
    void whenGoogleDiscoveryCannotBeReadTheAnswerIsUnavailableNotAServerError() throws Exception {
        Supplier<JWKSource<SecurityContext>> failing = () -> {
            throw new IllegalStateException("Could not read Google discovery");
        };
        NimbusGoogleIdentityVerifier offline = new NimbusGoogleIdentityVerifier(CLIENT_ID, failing, CLOCK);

        assertThatThrownBy(() -> offline.verify(token(claims())))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.GOOGLE_UNAVAILABLE);
    }

    @Test
    void aTokenThatCannotBeReadNeverReachesTheNetwork() {
        AtomicInteger lookups = new AtomicInteger();
        Supplier<JWKSource<SecurityContext>> counting = () -> {
            lookups.incrementAndGet();
            return new ImmutableJWKSet<>(new JWKSet(signing.toPublicJWK()));
        };
        NimbusGoogleIdentityVerifier counted = new NimbusGoogleIdentityVerifier(CLIENT_ID, counting, CLOCK);

        assertThatThrownBy(() -> counted.verify("not.a.jwt")).isInstanceOf(ApiException.class);
        assertThat(lookups).hasValue(0);
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static NimbusGoogleIdentityVerifier verifier(String clientId) {
        JWKSource<SecurityContext> keys = new ImmutableJWKSet<>(new JWKSet(signing.toPublicJWK()));
        Supplier<JWKSource<SecurityContext>> supplier = () -> keys;
        return new NimbusGoogleIdentityVerifier(clientId, supplier, CLOCK);
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(CLIENT_ID)
                .subject("1234567890")
                .claim("email", "ana@gmail.com")
                .claim("email_verified", true)
                .issueTime(Date.from(NOW.minusSeconds(60)))
                .expirationTime(Date.from(NOW.plusSeconds(3000)));
    }

    private static String token(JWTClaimsSet.Builder builder) throws JOSEException {
        return sign(builder.build(), signing);
    }

    private static String sign(JWTClaimsSet claims, RSAKey key) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private void assertInvalid(String credential) {
        assertThatThrownBy(() -> verifier.verify(credential))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo((URI) ErrorTypes.INVALID_GOOGLE_CREDENTIAL);
    }
}
