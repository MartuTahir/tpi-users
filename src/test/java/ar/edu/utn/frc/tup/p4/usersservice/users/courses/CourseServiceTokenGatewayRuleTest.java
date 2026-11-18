package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.InternalServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reproduces the Gateway rule for tenant-scoped service routes: the token's
 * {@code org_id} claim must be present and equal to the {@code organization_id}
 * query parameter, otherwise the Gateway answers 403 (ORGANIZATION_REQUIRED or
 * ORGANIZATION_MISMATCH). Uses the real provider, so the claim is signed, not mocked.
 */
class CourseServiceTokenGatewayRuleTest {

    private static final String PATH = "/api/course/course-cohorts/roster-membership";

    private final RSAKey signingKey = generateKey();
    private final AtomicReference<URI> requestUri = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private HttpServer server;
    private CourseRosterClient client;

    @BeforeEach
    void startGatewayStub() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(PATH, exchange -> {
            requestUri.set(exchange.getRequestURI());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        JwtProperties jwt = new JwtProperties("users-service",
                Duration.ofMinutes(15), Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(1),
                "unused-private-key", "unused-public-keys", "gateway-rule-key", Duration.ofMinutes(5), Duration.ofMinutes(10));
        var provider = new InternalServiceTokenProvider(new TokenService(keyProvider(), jwt), jwt, "users-service");
        client = new CourseRosterClient(provider, new CourseClientProperties(
                "http://127.0.0.1:" + server.getAddress().getPort(), PATH, "course-service",
                "course.enrollment.read", Duration.ofSeconds(3)));
    }

    @AfterEach
    void stopGatewayStub() {
        server.stop(0);
    }

    @Test
    void the_token_org_id_claim_equals_the_organization_id_query_parameter() throws Exception {
        UUID organization = UUID.randomUUID();

        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", organization);

        assertThat(claimOrgId()).isEqualTo(queryOrganizationId()).isEqualTo(organization.toString());
    }

    @Test
    void each_organization_is_sent_with_its_own_matching_token() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", first);
        assertThat(claimOrgId()).isEqualTo(queryOrganizationId()).isEqualTo(first.toString());

        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", second);
        assertThat(claimOrgId()).isEqualTo(queryOrganizationId()).isEqualTo(second.toString());
    }

    private String claimOrgId() throws Exception {
        String jwt = authorization.get().substring("Bearer ".length());
        return SignedJWT.parse(jwt).getJWTClaimsSet().getStringClaim("org_id");
    }

    private String queryOrganizationId() {
        for (String pair : URLDecoder.decode(requestUri.get().getRawQuery(), StandardCharsets.UTF_8).split("&")) {
            if (pair.startsWith("organization_id=")) {
                return pair.substring("organization_id=".length());
            }
        }
        return null;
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
            return new RSAKeyGenerator(2048).keyID("gateway-rule-key").generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not create the test signing key", exception);
        }
    }
}
