package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProblemJsonWriterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T15:04:05.678Z"), ZoneOffset.UTC);

    private final ObjectMapper mapper = new ObjectMapper();
    private final ProblemJsonWriter writer = new ProblemJsonWriter(mapper, CLOCK);

    @Test
    void it_writes_the_full_contract_with_the_status_and_type_of_the_code() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.addHeader("X-Request-Id", "req-42");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.write(request, response, UsersErrorCode.UNAUTHENTICATED, "Not authenticated",
                "The request does not contain validated identity headers.", null);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).isEqualTo("application/problem+json;charset=UTF-8");
        JsonNode json = mapper.readTree(response.getContentAsByteArray());
        assertThat(json.fieldNames()).toIterable().containsExactly("type", "title", "status", "detail",
                "instance", "request_id", "code", "params", "errors", "timestamp");
        assertThat(json.get("type").asText()).isEqualTo("https://tpi.utn.frc/errors/not-authenticated");
        assertThat(json.get("title").asText()).isEqualTo("Not authenticated");
        assertThat(json.get("status").asInt()).isEqualTo(401);
        assertThat(json.get("instance").asText()).isEqualTo("/api/users/me");
        assertThat(json.get("request_id").asText()).isEqualTo("req-42");
        assertThat(json.get("code").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(json.get("params").isObject()).isTrue();
        assertThat(json.get("params")).isEmpty();
        assertThat(json.get("errors").isArray()).isTrue();
        assertThat(json.get("errors")).isEmpty();
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-10-12T15:04:05Z");
    }

    @Test
    void it_carries_params_and_leaves_request_id_out_when_the_header_is_missing_or_unsafe() throws Exception {
        MockHttpServletRequest missing = new MockHttpServletRequest("POST", "/x");
        MockHttpServletRequest unsafe = new MockHttpServletRequest("POST", "/x");
        unsafe.addHeader("X-Request-Id", "has space\"}");
        MockHttpServletResponse first = new MockHttpServletResponse();
        MockHttpServletResponse second = new MockHttpServletResponse();

        writer.write(missing, first, UsersErrorCode.PAYLOAD_TOO_LARGE, "Invalid request", "too big",
                Map.of("max", 262_144L));
        writer.write(unsafe, second, UsersErrorCode.PAYLOAD_TOO_LARGE, "Invalid request", "too big", Map.of());

        JsonNode json = mapper.readTree(first.getContentAsByteArray());
        assertThat(first.getStatus()).isEqualTo(413);
        assertThat(json.has("request_id")).isFalse();
        assertThat(json.get("params").get("max").asLong()).isEqualTo(262_144L);
        assertThat(mapper.readTree(second.getContentAsByteArray()).has("request_id")).isFalse();
    }

    @Test
    void it_escapes_what_comes_from_the_request_instead_of_concatenating_it() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/a\"b\\c\nd");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.write(request, response, UsersErrorCode.FORBIDDEN, "Access denied", "no", null);

        assertThat(mapper.readTree(response.getContentAsByteArray()).get("instance").asText())
                .isEqualTo("/a\"b\\c\nd");
    }

    @Test
    void it_writes_utf_8_whatever_the_default_charset_is() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.write(request, response, UsersErrorCode.FORBIDDEN, "Acceso denegado", "No tenés permiso: ñandú ✓",
                null);

        String raw = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(raw).contains("No tenés permiso: ñandú ✓");
        assertThat(response.getCharacterEncoding()).isEqualTo("UTF-8");
        assertThat(response.getContentLength()).isEqualTo(response.getContentAsByteArray().length);
    }

    @Test
    void the_timestamp_is_utc_with_a_zone_and_without_fractions() {
        Clock offset = Clock.fixed(Instant.parse("2026-01-02T03:04:05.999Z"), ZoneOffset.ofHours(-3));

        assertThat(ProblemJsonWriter.timestamp(offset)).isEqualTo("2026-01-02T03:04:05Z");
        assertThat(List.of(ProblemJsonWriter.timestamp(CLOCK))).allMatch(t -> t.endsWith("Z"));
    }
}
