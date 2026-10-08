package ar.edu.utn.frc.tup.p4.usersservice;

import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.AssetController;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.PublicAssetController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks that the committed OpenAPI artifact documents the conditional asset API and
 * that every response code declared by an asset controller is present in that artifact.
 *
 * <p>Regenerate the minified contract with the local stack running and the asset flag
 * enabled: {@code curl -fsS http://localhost:3000/api/users/public/v3/api-docs | jq -c . > docs/api_doc/swagger.json}.
 * A generated-spec comparison requires a full application context, which currently
 * needs Docker-backed MySQL and Redis; the known duplicate V92 migrations prevent it
 * from starting. This fast test checks the committed artifact and declared response codes.
 */
class AssetOpenApiContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String UPLOAD = "/api/users/assets/upload-url";
    private static final String CONFIRM = "/api/users/assets/confirm";
    private static final String PUBLIC_ASSET = "/api/users/public/assets/{hash}";

    @Test
    void upload_url_contract_matches_controller_responses() throws Exception {
        JsonNode spec = readSpec();
        JsonNode operation = spec.path("paths").path(UPLOAD).path("post");

        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.path("security").toString()).contains("serviceToken");
        assertThat(operation.path("description").asText()).contains("users.assets.write")
                .contains("users.assets.enabled=true");
        assertProperties(spec, requestSchema(operation), "content_type", "size");
        assertProperties(spec, responseSchema(operation), "url", "key", "expires_at");
        assertThat(resolve(spec, requestSchema(operation)).path("properties").has("contentType")).isFalse();
        assertDeclaredResponsesInSpec(AssetController.class, "uploadUrl", operation);
        assertProblemResponse(operation, "400");
        assertProblemResponse(operation, "403");
        assertProblemResponse(operation, "503");
    }

    @Test
    void confirm_contract_documents_error_causes_and_controller_responses() throws Exception {
        JsonNode spec = readSpec();
        JsonNode operation = spec.path("paths").path(CONFIRM).path("post");

        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.path("description").asText()).contains("users.assets.enabled=true");
        assertProperties(spec, requestSchema(operation), "key");
        assertProperties(spec, responseSchema(operation), "hash", "size", "content_type");
        assertThat(resolve(spec, responseSchema(operation)).path("properties").has("contentType")).isFalse();
        assertDeclaredResponsesInSpec(AssetController.class, "confirm", operation);
        assertProblemResponse(operation, "400");
        assertProblemResponse(operation, "403");
        assertProblemResponse(operation, "503");
        assertProblemResponse(operation, "429");
        assertProblemResponse(operation, "507");
        assertThat(operation.path("responses").path("400").path("description").asText())
                .contains("asset-not-uploaded", "invalid-asset");
        assertThat(operation.path("responses").path("403").path("description").asText())
                .contains("pending key belongs to another service");
        assertThat(operation.path("responses").path("429").path("description").asText())
                .contains("All confirmation slots are busy");
        assertThat(operation.path("responses").path("507").path("description").asText())
                .contains("storage quota is exhausted");
    }

    @Test
    void get_contract_documents_stored_content_type_and_real_error_codes() throws Exception {
        JsonNode spec = readSpec();
        JsonNode operation = spec.path("paths").path(PUBLIC_ASSET).path("get");

        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.path("description").asText()).contains("users.assets.enabled=true");
        assertThat(operation.path("responses").path("200").path("content").path("*/*")
                .path("schema").path("format").asText()).isEqualTo("binary");
        assertThat(operation.path("responses").path("200").path("content").has("application/octet-stream"))
                .isFalse();
        assertThat(operation.path("responses").path("304").has("content")).isFalse();
        assertThat(operation.path("responses").path("304").path("headers").has("ETag")).isTrue();
        assertThat(operation.path("responses").path("304").path("headers").has("Cache-Control")).isTrue();
        assertDeclaredResponsesInSpec(PublicAssetController.class, "get", operation);
        assertThat(operation.path("responses").has("400")).isFalse();
        assertProblemResponse(operation, "404");
        assertProblemResponse(operation, "503");
        assertThat(operation.path("responses").path("404").path("description").asText())
                .contains("hash format is invalid or no asset exists");
        assertThat(operation.path("security").isMissingNode() || operation.path("security").isEmpty())
                .isTrue();
    }

    @Test
    void head_contract_documents_bodyless_cache_responses_and_real_error_codes() throws Exception {
        JsonNode spec = readSpec();
        JsonNode operation = spec.path("paths").path(PUBLIC_ASSET).path("head");

        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.path("description").asText()).contains("users.assets.enabled=true");
        JsonNode headers = operation.path("responses").path("200").path("headers");
        assertThat(headers.has("ETag")).isTrue();
        assertThat(headers.has("Cache-Control")).isTrue();
        assertThat(headers.has("Content-Length")).isTrue();
        assertThat(headers.has("Content-Type")).isTrue();
        JsonNode notModified = operation.path("responses").path("304");
        assertThat(notModified.has("content")).isFalse();
        assertThat(notModified.path("headers").has("ETag")).isTrue();
        assertThat(notModified.path("headers").has("Cache-Control")).isTrue();
        assertDeclaredResponsesInSpec(PublicAssetController.class, "head", operation);
        assertThat(operation.path("responses").has("400")).isFalse();
        assertProblemResponse(operation, "404");
        assertProblemResponse(operation, "503");
        assertThat(operation.path("security").isMissingNode() || operation.path("security").isEmpty())
                .isTrue();
    }

    private static JsonNode readSpec() throws IOException, URISyntaxException {
        return JSON.readTree(Files.readString(locateSwagger()));
    }

    private static Path locateSwagger() throws URISyntaxException {
        List<Path> starts = List.of(
                Path.of(AssetOpenApiContractTest.class.getProtectionDomain().getCodeSource()
                        .getLocation().toURI()).toAbsolutePath(),
                Path.of("").toAbsolutePath());
        for (Path start : starts) {
            for (Path current = start; current != null; current = current.getParent()) {
                Path candidate = current.resolve("docs/api_doc/swagger.json");
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        throw new IllegalStateException("Could not locate docs/api_doc/swagger.json from the classpath or project dir");
    }

    private static void assertDeclaredResponsesInSpec(Class<?> controller, String methodName,
                                                       JsonNode operation) throws NoSuchMethodException {
        Method method = Arrays.stream(controller.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException(controller.getName() + "." + methodName));
        for (ApiResponse response : method.getAnnotationsByType(ApiResponse.class)) {
            assertThat(operation.path("responses").has(response.responseCode()))
                    .as("controller response %s must appear in committed OpenAPI for %s.%s",
                            response.responseCode(), controller.getSimpleName(), methodName)
                    .isTrue();
        }
    }

    private static JsonNode requestSchema(JsonNode operation) {
        return operation.path("requestBody").path("content").path("application/json").path("schema");
    }

    private static JsonNode responseSchema(JsonNode operation) {
        JsonNode responses = operation.path("responses");
        for (String status : new String[] {"200", "201"}) {
            JsonNode content = responses.path(status).path("content");
            if (!content.isMissingNode() && !content.isEmpty()) {
                return content.elements().next().path("schema");
            }
        }
        return JSON.getNodeFactory().nullNode();
    }

    private static void assertProperties(JsonNode spec, JsonNode schemaReference, String... expected) {
        JsonNode properties = resolve(spec, schemaReference).path("properties");
        for (String property : expected) {
            assertThat(properties.has(property)).as("missing property %s", property).isTrue();
        }
    }

    private static JsonNode resolve(JsonNode spec, JsonNode schemaReference) {
        String ref = schemaReference.path("$ref").asText();
        assertThat(ref).isNotBlank();
        return spec.at(ref.replace("#", ""));
    }

    private static void assertProblemResponse(JsonNode operation, String status) {
        JsonNode content = operation.path("responses").path(status).path("content");
        assertThat(content.has("application/problem+json"))
                .as("response %s must use application/problem+json", status)
                .isTrue();
        assertThat(content.path("application/problem+json").path("schema").path("$ref").asText())
                .contains("ProblemDetail");
    }
}
