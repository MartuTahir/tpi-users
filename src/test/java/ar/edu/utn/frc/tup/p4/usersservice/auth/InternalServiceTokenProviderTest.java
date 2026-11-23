package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.InternalServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.text.ParseException;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Organization-scoped service tokens: the claim, the cache key and the cache bound. */
class InternalServiceTokenProviderTest {

    private static final String AUDIENCE = "course-service";
    private static final Set<String> SCOPES = Set.of("course.enrollment.read");
    private static final int MAX_ENTRIES = 2;

    private final RSAKey signingKey = generateKey();
    private final JwtProperties jwtProperties = new JwtProperties("users-service",
            Duration.ofMinutes(15), Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(1),
            "unused-private-key", "unused-public-keys", "provider-test-key",
            Duration.ofMinutes(5), Duration.ofMinutes(10));
    private final TokenService tokenService = new TokenService(keyProvider(), jwtProperties);
    private final InternalServiceTokenProvider provider =
            new InternalServiceTokenProvider(tokenService, jwtProperties, "users-service", MAX_ENTRIES);

    @Test
    void a_token_with_an_organization_carries_the_org_id_claim() throws Exception {
        UUID organization = UUID.randomUUID();

        JWTClaimsSet claims = decode(provider.tokenFor(AUDIENCE, SCOPES, organization));

        assertThat(claims.getStringClaim("org_id")).isEqualTo(organization.toString());
        assertThat(claims.getStringClaim("type")).isEqualTo("service");
        assertThat(claims.getAudience()).containsExactly(AUDIENCE);
    }

    @Test
    void a_token_without_an_organization_carries_no_org_id_claim() throws Exception {
        assertThat(decode(provider.tokenFor(AUDIENCE, SCOPES)).getClaim("org_id")).isNull();
    }

    @Test
    void a_null_organization_is_rejected_instead_of_falling_back_to_an_orgless_token() {
        assertThatThrownBy(() -> provider.tokenFor(AUDIENCE, SCOPES, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void two_organizations_get_two_different_tokens() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        String tokenA = provider.tokenFor(AUDIENCE, SCOPES, a);
        String tokenB = provider.tokenFor(AUDIENCE, SCOPES, b);

        assertThat(tokenB).isNotEqualTo(tokenA);
        assertThat(decode(tokenA).getStringClaim("org_id")).isEqualTo(a.toString());
        assertThat(decode(tokenB).getStringClaim("org_id")).isEqualTo(b.toString());
    }

    @Test
    void the_same_organization_reuses_its_token() {
        UUID organization = UUID.randomUUID();

        assertThat(provider.tokenFor(AUDIENCE, SCOPES, organization))
                .isEqualTo(provider.tokenFor(AUDIENCE, SCOPES, organization));
    }

    @Test
    void the_orgless_token_is_not_reused_for_an_organization() {
        String orgless = provider.tokenFor(AUDIENCE, SCOPES);

        assertThat(provider.tokenFor(AUDIENCE, SCOPES, UUID.randomUUID())).isNotEqualTo(orgless);
    }

    @Test
    void the_cache_never_grows_past_its_bound_and_every_token_keeps_its_organization() throws Exception {
        for (int i = 0; i < MAX_ENTRIES * 3; i++) {
            UUID organization = UUID.randomUUID();
            String token = provider.tokenFor(AUDIENCE, SCOPES, organization);
            assertThat(decode(token).getStringClaim("org_id")).isEqualTo(organization.toString());
            assertThat(provider.cachedTokens()).isLessThanOrEqualTo(MAX_ENTRIES);
        }
    }

    private static JWTClaimsSet decode(String jwt) throws ParseException {
        return SignedJWT.parse(jwt).getJWTClaimsSet();
    }

    private SigningKeyProvider keyProvider() {
        return new SigningKeyProvider() {
            @Override
            public RSAKey signingKey() {
                return signingKey;
            }

            @Override
            public JWKSet publicJwks() {
                return new JWKSet(signingKey.toPublicJWK());
            }
        };
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("provider-test-key").generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not create the test signing key", exception);
        }
    }
}
