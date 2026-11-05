package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** HTTP security and gate behavior for asset routes without configured storage. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.assets.enabled=true", "users.assets.sweep-enabled=false",
        "users.storage.access-key=", "users.storage.secret-key="})
class AssetControllerIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String UPLOAD = "/api/users/assets/upload-url";
    private static final String CONFIRM = "/api/users/assets/confirm";
    private static final String BODY = "{\"content_type\":\"image/png\",\"size\":100}";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Test
    void authorizedServiceReachesStorageAndMissingScopeIsDenied() throws Exception {
        HttpResponse<String> ok = post(UPLOAD, BODY, IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_ID, "roadmap-service", IdentityHeaders.SERVICE_SCOPES,
                "MS,users.assets.write");
        assertThat(ok.statusCode()).isEqualTo(503);
        assertThat(ok.body()).contains("storage-unavailable");

        HttpResponse<String> denied = post(UPLOAD, BODY, IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_ID, "roadmap-service", IdentityHeaders.SERVICE_SCOPES,
                "MS,users.profile.read");
        assertThat(denied.statusCode()).isEqualTo(403);
        assertProblem(denied, 403, "access-denied");
        assertProblem(post(CONFIRM, "{\"key\":\"pending/roadmap-service/"
                + UUID.randomUUID() + "\"}", IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_ID, "roadmap-service", IdentityHeaders.SERVICE_SCOPES,
                "MS,users.profile.read"), 403, "access-denied");
    }

    @Test
    void noIdentityPersonAndUnsafeServiceAreRejected() throws Exception {
        HttpResponse<String> noIdentity = post(UPLOAD, BODY);
        assertThat(noIdentity.statusCode()).isEqualTo(401);
        assertThat(noIdentity.body()).contains("not-authenticated");

        HttpResponse<String> person = post(UPLOAD, BODY, IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, UUID.randomUUID().toString(), IdentityHeaders.USER_ROLES, "ADMIN");
        assertThat(person.statusCode()).isIn(401, 403);

        HttpResponse<String> unsafe = post(UPLOAD, BODY, IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_ID, "../evil", IdentityHeaders.SERVICE_SCOPES, "MS,users.assets.write");
        assertThat(unsafe.statusCode()).isEqualTo(403);
    }

    @Test
    void publicRouteIsAnonymousAndOpenApiDocumentsTheServiceScheme() throws Exception {
        HttpResponse<String> publicRead = get("/api/users/public/assets/" + "c".repeat(64));
        assertThat(publicRead.statusCode()).isEqualTo(503);
        assertThat(publicRead.body()).contains("storage-unavailable");

        HttpResponse<String> openApi = get("/api/users/public/v3/api-docs");
        JsonNode spec = JSON.readTree(openApi.body());
        assertThat(spec.at("/paths").has(UPLOAD)).isTrue();
        assertThat(spec.at("/paths").has(CONFIRM)).isTrue();
        assertThat(spec.at("/components/securitySchemes/serviceToken").isMissingNode()).isFalse();
        assertThat(spec.at("/paths/~1api~1users~1assets~1upload-url/post/security").toString())
                .contains("serviceToken");
        assertThat(spec.at("/paths/~1api~1users~1public~1assets~1{hash}/get/responses/503")
                .isMissingNode()).isFalse();
        assertThat(spec.at("/paths/~1api~1users~1public~1assets~1{hash}/head/responses/503")
                .isMissingNode()).isFalse();
    }

    @Test
    void invalidBodiesAndMalformedHashesReturnTypedProblems() throws Exception {
        for (String body : new String[] {"{", "{}", "{\"content_type\":\"image/png\",\"size\":0}"}) {
            assertProblem(post(UPLOAD, body, IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                    IdentityHeaders.SERVICE_ID, "roadmap-service", IdentityHeaders.SERVICE_SCOPES,
                    "MS,users.assets.write"), 400, "validation");
        }
        assertProblem(get("/api/users/public/assets/not-a-hash"), 404, "asset-not-found");
        assertProblem(get("/api/users/public/assets/" + "c".repeat(64)), 503, "storage-unavailable");
    }

    private static void assertProblem(HttpResponse<String> response, int status, String type) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")
                .map(value -> MediaType.parseMediaType(value).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)))
                .hasValue(true);
        assertThat(JSON.readTree(response.body()).path("type").asText()).endsWith(type);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
