package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real S3 connection failures must become typed HTTP errors before streaming starts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.assets.enabled=true", "users.assets.sweep-enabled=false",
        "users.storage.endpoint=http://127.0.0.1:1", "users.storage.access-key=test-access",
        "users.storage.secret-key=test-secret"})
class AssetStorageUnavailableIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Test
    void anonymousReadAndHeadReturnProblemWhenStorageCannotBeReached() throws Exception {
        for (String method : new String[] {"GET", "HEAD"}) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/api/users/public/assets/" + "a".repeat(64)))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
            if ("GET".equals(method)) {
                assertThat(JSON.readTree(response.body()).path("type").asText()).endsWith("storage-unavailable");
            } else {
                assertThat(response.body()).isEmpty();
            }
        }
    }

    @Test
    void scopedConfirmationReturnsProblemWhenStorageCannotBeReached() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/users/assets/confirm"))
                .header("Content-Type", "application/json")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "roadmap-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.assets.write")
                .POST(HttpRequest.BodyPublishers.ofString("{\"key\":\"pending/roadmap-service/"
                        + UUID.randomUUID() + "\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(JSON.readTree(response.body()).path("type").asText()).endsWith("storage-unavailable");
    }
}
