package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #159: every 4xx/5xx the service answers over HTTP is an
 * {@code application/problem+json} with the same key set, whoever produced it
 * (the advice, the security chain, a servlet filter or Boot's own error page).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ErrorContractIT.Boom.class)
class ErrorContractIT extends AbstractIntegrationTest {
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> KEYS = List.of("type", "title", "status", "detail", "instance", "code",
            "params", "errors", "timestamp");
    private static final String PUBLIC = "/api/users/public";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired FactoryPackSeeder packs;
    @Autowired InitialPackAssignment initialPacks;

    /** A route that fails the way a bug does, with an internal-looking message. */
    @RestController
    static class Boom {
        @GetMapping("/api/users/public/test-boom")
        String boom() {
            throw new IllegalStateException("jdbc:mysql://db-internal:3306/users refused for com.acme.SecretService");
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode assertContract(HttpResponse<String> response, int status, String code) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        JsonNode body = JSON.readTree(response.body());
        KEYS.forEach(key -> assertThat(body.has(key)).as("key %s in %s", key, response.body()).isTrue());
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("type").asText()).startsWith("https://tpi.utn.frc/errors/");
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(body.get("params").isObject()).isTrue();
        assertThat(body.get("errors").isArray()).isTrue();
        assertThat(body.get("timestamp").asText()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z");
        return body;
    }

    @Test
    void a_request_without_identity_is_401_unauthenticated() throws Exception {
        HttpResponse<String> response = send(request("/api/users/me").GET().build());

        JsonNode body = assertContract(response, 401, "UNAUTHENTICATED");
        assertThat(body.get("type").asText()).endsWith("/not-authenticated");
        assertThat(body.get("instance").asText()).isEqualTo("/api/users/me");
    }

    @Test
    void a_caller_without_the_scope_is_403_forbidden_and_the_type_is_the_one_it_always_was() throws Exception {
        HttpResponse<String> response = send(request("/api/users/profile/" + UUID.randomUUID() + "/mini")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "something.else")
                .GET().build());

        JsonNode body = assertContract(response, 403, "FORBIDDEN");
        assertThat(body.get("type").asText()).endsWith("/access-denied");
    }

    @Test
    void an_unknown_route_is_404_route_not_found_and_echoes_the_request_id() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/does-not-exist")
                .header("X-Request-Id", "req-404").GET().build());

        JsonNode body = assertContract(response, 404, "ROUTE_NOT_FOUND");
        assertThat(body.get("type").asText()).endsWith("/route-not-found");
        assertThat(body.get("request_id").asText()).isEqualTo("req-404");
    }

    @Test
    void a_verb_the_route_does_not_support_is_405_method_not_allowed_with_the_verb() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/legal/terms")
                .method("DELETE", HttpRequest.BodyPublishers.noBody()).build());

        JsonNode body = assertContract(response, 405, "METHOD_NOT_ALLOWED");
        assertThat(body.get("type").asText()).endsWith("/route-not-found");
        assertThat(body.get("params").get("method").asText()).isEqualTo("DELETE");
        assertThat(response.headers().firstValue("Allow").orElse("")).contains("GET");
    }

    @Test
    void an_accept_nobody_can_satisfy_is_406_not_acceptable() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/legal/terms")
                .header("Accept", "application/xml").GET().build());

        assertContract(response, 406, "NOT_ACCEPTABLE");
    }

    @Test
    void another_restrictive_accept_is_still_a_problem_json_406_not_an_empty_one() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/legal/terms")
                .header("Accept", "text/csv").GET().build());

        JsonNode body = assertContract(response, 406, "NOT_ACCEPTABLE");
        assertThat(body.get("type").asText()).endsWith("/not-acceptable");
        assertThat(response.body()).isNotBlank();
    }

    @Test
    void an_oversized_body_is_413_payload_too_large_with_the_limit_and_the_request_id() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/login")
                .header("Content-Type", "application/json")
                .header("X-Request-Id", "req-413")
                .POST(HttpRequest.BodyPublishers.ofString("a".repeat(300_000))).build());

        JsonNode body = assertContract(response, 413, "PAYLOAD_TOO_LARGE");
        assertThat(body.get("type").asText()).endsWith("/validation");
        assertThat(body.get("params").get("max").asLong()).isEqualTo(262_144L);
        assertThat(body.get("request_id").asText()).isEqualTo("req-413");
        assertThat(body.get("detail").asText()).isEqualTo("The request body exceeds the maximum allowed size.");
    }

    @Test
    void an_unsupported_content_type_is_415() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/login")
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("email=a")).build());

        assertContract(response, 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void a_malformed_json_body_is_400_with_an_unnamed_invalid_format_error() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/login")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\": ")).build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        assertThat(body.get("errors")).hasSize(1);
        assertThat(body.get("errors").get(0).get("field").isNull()).isTrue();
        assertThat(body.get("errors").get(0).get("code").asText()).isEqualTo("VALIDATION_INVALID_FORMAT");
    }

    @Test
    void bean_validation_lists_each_invalid_field_by_its_wire_name_and_keeps_the_detail() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/login")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        List<String> fields = StreamSupport.stream(body.get("errors").spliterator(), false)
                .map(error -> error.get("field").asText()).sorted().toList();
        assertThat(fields).containsExactly("email", "organization_slug", "password");
        body.get("errors").forEach(error -> {
            assertThat(error.get("code").asText()).isEqualTo("VALIDATION_REQUIRED");
            assertThat(error.get("params").isObject()).isTrue();
        });
        assertThat(body.get("detail").asText()).contains("email: ").contains("password: ");
    }

    @Test
    void a_missing_request_parameter_is_400_with_the_parameter_in_errors() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/registration/secondary-email/confirm").GET().build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        assertThat(body.get("errors").get(0).get("field").asText()).isEqualTo("token");
        assertThat(body.get("errors").get(0).get("code").asText()).isEqualTo("VALIDATION_REQUIRED");
    }

    @Test
    void a_pagination_size_out_of_range_is_a_validation_error_with_the_bounds_and_the_same_detail()
            throws Exception {
        User admin = User.createForOrganization(TUP_ID, "First", "Last", "contract-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.ADMIN, "v1");
        admin.forceStatusForTest(AccountStatus.ACTIVE);
        admin.completeOnboarding(true);
        admin.clearFirstLogin();
        UUID adminId = users.saveAndFlush(admin).getId();
        packs.seed();
        initialPacks.forRole(adminId, Role.ADMIN);

        HttpResponse<String> response = send(request("/api/users/whitelist?page=0&size=101")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, adminId.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .GET().build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        assertThat(body.get("type").asText()).endsWith("/validation");
        assertThat(body.get("detail").asText()).isEqualTo("Page size must be between 1 and 100.");
        assertThat(body.get("errors")).hasSize(1);
        JsonNode item = body.get("errors").get(0);
        assertThat(item.get("field").asText()).isEqualTo("size");
        assertThat(item.get("code").asText()).isEqualTo("VALIDATION_OUT_OF_RANGE");
        assertThat(item.get("params").get("min").asInt()).isEqualTo(1);
        assertThat(item.get("params").get("max").asInt()).isEqualTo(100);
    }

    @Test
    void an_unsupported_grant_type_is_a_validation_error_naming_the_allowed_one() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"client_id\":\"c\",\"client_secret\":\"s\",\"grant_type\":\"password\",\"scope\":\"x\"}")).build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        assertThat(body.get("detail").asText()).isEqualTo("Unsupported grantType: password");
        JsonNode item = body.get("errors").get(0);
        assertThat(item.get("field").asText()).isEqualTo("grant_type");
        assertThat(item.get("code").asText()).isEqualTo("VALIDATION_INVALID_VALUE");
        assertThat(item.get("params").get("allowed").get(0).asText()).isEqualTo("client_credentials");
    }

    @Test
    void a_very_long_grant_type_is_reflected_capped_at_64_characters() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/auth/token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"client_id\":\"c\",\"client_secret\":\"s\","
                        + "\"grant_type\":\"" + "g".repeat(500) + "\",\"scope\":\"x\"}")).build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        assertThat(body.get("detail").asText()).isEqualTo("Unsupported grantType: " + "g".repeat(64) + "...");
    }

    @Test
    void a_grant_type_with_an_emoji_across_the_cut_keeps_the_whole_emoji() throws Exception {
        String emoji = "😀";
        String prefix = "x".repeat(63);
        HttpResponse<String> response = send(request(PUBLIC + "/auth/token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"client_id\":\"c\",\"client_secret\":\"s\","
                        + "\"grant_type\":\"" + prefix + emoji + "extra\",\"scope\":\"x\"}")).build());

        JsonNode body = assertContract(response, 400, "VALIDATION_ERROR");
        String detail = body.get("detail").asText();
        assertThat(detail).isEqualTo("Unsupported grantType: " + prefix + emoji + "...");
        assertThat(detail.codePoints().noneMatch(cp -> Character.getType(cp) == Character.SURROGATE)).isTrue();
    }

    @Test
    void an_unexpected_exception_is_500_internal_error_without_internal_details() throws Exception {
        HttpResponse<String> response = send(request(PUBLIC + "/test-boom").GET().build());

        JsonNode body = assertContract(response, 500, "INTERNAL_ERROR");
        assertThat(response.body()).doesNotContain("jdbc").doesNotContain("SecretService")
                .doesNotContain("IllegalStateException").doesNotContain("db-internal");
        assertThat(body.get("detail").asText()).isEqualTo("An unexpected error occurred.");
    }
}
