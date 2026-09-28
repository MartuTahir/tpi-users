package ar.edu.utn.frc.tup.p4.usersservice.auth.keys;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-18 over a real socket: the JWKS is anonymous and publishes ONLY public
 * material.
 *
 * <p>SigningKeyProviderTest already checks the provider's JWKSet in-process.
 * What that test cannot see is the HTTP boundary: the security chain must let
 * the request through WITHOUT Authorization, the controller must answer 200,
 * and the JSON that Jackson writes is the actual contract the gateway
 * consumes. The private-parameter assert guards the controller's
 * serialization: Nimbus strips private members by default, so it fails the day
 * the response is built without that stripping (toJSONObject(false) or
 * hand-built JSON) — not when a provider holds a private key.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JwksIT extends AbstractIntegrationTest {

    private static final String JWKS = "/.well-known/jwks.json";

    /** RFC 7518 §6.3.2: private parameters a public JWK must never carry. */
    private static final List<String> PRIVATE_PARAMETERS =
            List.of("d", "p", "q", "dp", "dq", "qi");

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;

    @Test
    void anonymousRequestPublishesOnlyPublicKeys() throws Exception {
        // No Authorization header is set on this request, by design: the
        // endpoint is public and the gateway fetches the keys anonymously.
        HttpResponse<String> res = CLIENT.send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + JWKS))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).isEqualTo(200);

        JsonNode keys = JSON.readTree(res.body()).get("keys");
        assertThat(keys).isNotNull();
        assertThat(keys).isNotEmpty();

        for (JsonNode key : keys) {
            assertThat(key.path("kty").asText()).isEqualTo("RSA");
            assertThat(key.hasNonNull("kid")).as("kid missing in %s", key).isTrue();
            assertThat(key.hasNonNull("n")).as("modulus missing in %s", key).isTrue();
            assertThat(key.hasNonNull("e")).as("exponent missing in %s", key).isTrue();
            for (String parameter : PRIVATE_PARAMETERS) {
                assertThat(key.has(parameter))
                        .as("private parameter '%s' leaked in %s", parameter, key)
                        .isFalse();
            }
        }

        // The fixture mounted only the active key; seeing its kid proves the
        // endpoint reads the configured directory and not a placeholder.
        assertThat(keys).anySatisfy(key ->
                assertThat(key.get("kid").asText()).isEqualTo("dev"));
    }
}
