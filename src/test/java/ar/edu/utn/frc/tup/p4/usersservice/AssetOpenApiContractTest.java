package ar.edu.utn.frc.tup.p4.usersservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the checked-in OpenAPI artifact documents the conditional asset API. */
class AssetOpenApiContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String UPLOAD = "/api/users/assets/upload-url";
    private static final String CONFIRM = "/api/users/assets/confirm";
    private static final String PUBLIC_ASSET = "/api/users/public/assets/{hash}";

    @Test
    void committed_spec_documents_asset_shapes_security_and_problem_responses() throws Exception {
        JsonNode spec = JSON.readTree(Files.readString(Path.of("docs/api_doc/swagger.json")));
        JsonNode paths = spec.path("paths");
        JsonNode upload = paths.path(UPLOAD).path("post");
        JsonNode confirm = paths.path(CONFIRM).path("post");
        JsonNode get = paths.path(PUBLIC_ASSET).path("get");
        JsonNode head = paths.path(PUBLIC_ASSET).path("head");

        assertThat(upload.isMissingNode()).isFalse();
        assertThat(confirm.isMissingNode()).isFalse();
        assertThat(get.isMissingNode()).isFalse();
        assertThat(head.isMissingNode()).isFalse();

        assertThat(upload.path("security").toString()).contains("serviceToken");
        assertThat(upload.path("description").asText()).contains("users.assets.write");
        assertProperties(spec, requestSchema(upload), "content_type", "size");
        assertProperties(spec, responseSchema(upload), "url", "key", "expires_at");
        assertProperties(spec, requestSchema(confirm), "key");
        assertProperties(spec, responseSchema(confirm), "hash", "size", "content_type");
        JsonNode uploadProperties = resolve(spec, requestSchema(upload)).path("properties");
        assertThat(uploadProperties.has("contentType")).isFalse();
        assertThat(resolve(spec, requestSchema(upload)).path("required").toString())
                .contains("content_type", "size");
        assertThat(resolve(spec, responseSchema(upload)).path("properties").has("expiresAt")).isFalse();
        assertThat(resolve(spec, responseSchema(confirm)).path("properties").has("contentType")).isFalse();
        assertThat(get.path("responses").path("200").path("content").path("application/octet-stream")
                .path("schema").path("format").asText()).isEqualTo("binary");
        for (JsonNode operation : new JsonNode[] {get, head}) {
            JsonNode headers = operation.path("responses").path("200").path("headers");
            assertThat(headers.has("ETag")).isTrue();
            assertThat(headers.has("Cache-Control")).isTrue();
            assertThat(headers.has("Content-Length")).isTrue();
            assertThat(headers.has("Content-Type")).isTrue();
            assertThat(headers.has("X-Content-Type-Options")).isTrue();
        }

        assertProblemResponse(upload, "400");
        assertProblemResponse(upload, "403");
        assertProblemResponse(upload, "503");
        assertProblemResponse(confirm, "400");
        assertProblemResponse(confirm, "403");
        assertProblemResponse(confirm, "503");
        assertProblemResponse(confirm, "429");
        assertProblemResponse(confirm, "507");
        assertThat(get.path("responses").path("304").has("content")).isFalse();
        for (JsonNode operation : new JsonNode[] {get, head}) {
            assertProblemResponse(operation, "400");
            assertProblemResponse(operation, "404");
            assertProblemResponse(operation, "503");
        }
        assertThat(get.path("security").isMissingNode() || get.path("security").isEmpty()).isTrue();
        assertThat(head.path("security").isMissingNode() || head.path("security").isEmpty()).isTrue();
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
