package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestBodyLimitFilterTest {

    private static final int MAX_BYTES = 262_144;
    private static final int TERMS_MAX_BYTES = 1_048_576;
    private static final String TERMS_VERSIONS = "/api/users/admin/legal/terms-versions";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T15:04:05Z"), ZoneOffset.UTC);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ProblemJsonWriter writer = new ProblemJsonWriter(objectMapper, CLOCK);
    private final RequestBodyLimitFilter filter =
            new RequestBodyLimitFilter(MAX_BYTES, TERMS_MAX_BYTES, "/api/users", writer);

    @Test
    void body_of_exactly_262144_bytes_passes_through_and_is_fully_readable() throws Exception {
        byte[] payload = new byte[MAX_BYTES];
        Arrays.fill(payload, (byte) 'a');
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        request.setContent(payload);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> readBytes = new AtomicReference<>();

        FilterChain chain = (req, res) -> readBytes.set(req.getInputStream().readAllBytes());
        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(readBytes.get()).hasSize(MAX_BYTES);
    }

    @Test
    void content_length_of_262145_bytes_is_rejected_with_413_before_reaching_the_chain() throws Exception {
        byte[] payload = new byte[MAX_BYTES + 1];
        Arrays.fill(payload, (byte) 'b');
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        request.addHeader("X-Request-Id", "req-limit-400");
        request.setContent(payload);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);

        FilterChain chain = (req, res) -> chainCalled.set(true);
        filter.doFilter(request, response, chain);

        assertThat(chainCalled.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        // `type`, `title`, `detail` and `request_id` are what they were before the 400 became a 413.
        assertThat(json.get("type").asText()).isEqualTo("https://tpi.utn.frc/errors/validation");
        assertThat(json.get("title").asText()).isEqualTo("Invalid request");
        assertThat(json.get("detail").asText()).isEqualTo("The request body exceeds the maximum allowed size.");
        assertThat(json.get("status").asInt()).isEqualTo(413);
        assertThat(json.get("instance").asText()).isEqualTo("/api/users/by-emails");
        assertThat(json.get("request_id").asText()).isEqualTo("req-limit-400");
        assertThat(json.get("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(json.get("params").get("max").asLong()).isEqualTo(MAX_BYTES);
        assertThat(json.get("errors").isArray()).isTrue();
        assertThat(json.get("errors")).isEmpty();
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-10-12T15:04:05Z");
    }

    @Test
    void chunked_body_without_content_length_up_to_262144_bytes_passes() throws Exception {
        byte[] payload = new byte[MAX_BYTES];
        Arrays.fill(payload, (byte) 'c');
        HttpServletRequest chunkedRequest = chunkedRequest(payload, null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> readBytes = new AtomicReference<>();

        FilterChain chain = (req, res) -> readBytes.set(req.getInputStream().readAllBytes());
        filter.doFilter(chunkedRequest, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(readBytes.get()).hasSize(MAX_BYTES);
    }

    @Test
    void chunked_body_exceeding_262144_bytes_cannot_be_read_past_cap_and_returns_413_payload_too_large() throws Exception {
        String secretTail = "secret@utn.edu.ar";
        byte[] payload = new byte[MAX_BYTES + secretTail.length()];
        Arrays.fill(payload, 0, MAX_BYTES, (byte) 'x');
        System.arraycopy(secretTail.getBytes(StandardCharsets.UTF_8), 0, payload, MAX_BYTES, secretTail.length());

        Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);

        try {
            HttpServletRequest chunkedRequest = chunkedRequest(payload, "req-chunked-400");
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicInteger bytesReadBeforeFailure = new AtomicInteger(0);

            FilterChain chain = (req, res) -> {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                InputStream in = req.getInputStream();
                byte[] chunk = new byte[4096];
                try {
                    int n;
                    while ((n = in.read(chunk)) != -1) {
                        buffer.write(chunk, 0, n);
                    }
                } catch (IOException ex) {
                    bytesReadBeforeFailure.set(buffer.size());
                    throw ex;
                }
            };

            filter.doFilter(chunkedRequest, response, chain);

            assertThat(bytesReadBeforeFailure.get()).isEqualTo(MAX_BYTES);
            assertThat(response.getStatus()).isEqualTo(413);
            assertThat(response.getContentType()).startsWith("application/problem+json");
            JsonNode json = objectMapper.readTree(response.getContentAsString());
            assertThat(json.get("type").asText()).isEqualTo("https://tpi.utn.frc/errors/validation");
            assertThat(json.get("status").asInt()).isEqualTo(413);
            assertThat(json.get("request_id").asText()).isEqualTo("req-chunked-400");
            assertThat(json.get("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
            assertThat(json.get("params").get("max").asLong()).isEqualTo(MAX_BYTES);

            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain(secretTail);
            }
        } finally {
            rootLogger.detachAppender(appender);
        }
    }

    @Test
    void single_byte_read_cannot_exceed_the_cap() throws Exception {
        byte[] payload = new byte[10];
        Arrays.fill(payload, (byte) 'z');
        RequestBodyLimitFilter smallFilter = new RequestBodyLimitFilter(4, TERMS_MAX_BYTES, "/api/users", writer);
        HttpServletRequest chunkedRequest = chunkedRequest(payload, null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicInteger count = new AtomicInteger(0);

        FilterChain chain = (req, res) -> {
            InputStream in = req.getInputStream();
            while (in.read() != -1) {
                count.incrementAndGet();
            }
        };

        smallFilter.doFilter(chunkedRequest, response, chain);

        assertThat(count.get()).isEqualTo(4);
        assertThat(response.getStatus()).isEqualTo(413);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("type").asText()).isEqualTo("https://tpi.utn.frc/errors/validation");
        assertThat(json.get("params").get("max").asLong()).isEqualTo(4);
    }

    @Test
    void an_unsafe_request_id_is_not_echoed_and_the_path_is_escaped() throws Exception {
        byte[] payload = new byte[MAX_BYTES + 1];
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/\"quoted\"");
        request.addHeader("X-Request-Id", "bad id\"}{");
        request.setContent(payload);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.has("request_id")).isFalse();
        assertThat(json.get("instance").asText()).isEqualTo("/api/users/\"quoted\"");
    }

    @ParameterizedTest
    @CsvSource({"POST," + TERMS_VERSIONS, "PATCH," + TERMS_VERSIONS + "/5f0c9a3e-1111-4222-8333-444455556666"})
    void creating_or_editing_a_terms_version_accepts_a_body_up_to_its_own_limit(String method, String path)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setContent(new byte[TERMS_MAX_BYTES]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> readBytes = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> readBytes.set(req.getInputStream().readAllBytes()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(readBytes.get()).hasSize(TERMS_MAX_BYTES);
    }

    @Test
    void a_terms_version_past_its_own_limit_is_rejected_and_reports_that_limit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", TERMS_VERSIONS);
        request.setContent(new byte[TERMS_MAX_BYTES + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chainCalled.set(true));

        assertThat(chainCalled.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(413);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("params").get("max").asLong()).isEqualTo(TERMS_MAX_BYTES);
    }

    @ParameterizedTest
    @CsvSource({
        "PATCH," + TERMS_VERSIONS,
        "POST," + TERMS_VERSIONS + "/5f0c9a3e-1111-4222-8333-444455556666",
        "POST," + TERMS_VERSIONS + "/",
        "PATCH," + TERMS_VERSIONS + "/",
        "POST," + TERMS_VERSIONS + "/5f0c9a3e-1111-4222-8333-444455556666/schedule",
        "PATCH," + TERMS_VERSIONS + "/5f0c9a3e-1111-4222-8333-444455556666/schedule",
        "POST,/api/users/admin/legal/terms-versions-other",
        "POST,/other" + TERMS_VERSIONS,
    })
    void any_other_route_or_verb_keeps_the_default_limit(String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setContent(new byte[MAX_BYTES + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        assertThat(response.getStatus()).isEqualTo(413);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("params").get("max").asLong()).isEqualTo(MAX_BYTES);
    }

    @Test
    void a_chunked_terms_version_cannot_be_read_past_its_own_limit() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", TERMS_VERSIONS);
        raw.setContent(new byte[TERMS_MAX_BYTES + 1]);
        HttpServletRequest chunked = new HttpServletRequestWrapper(raw) {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(chunked, response, (req, res) -> req.getInputStream().readAllBytes());

        assertThat(response.getStatus()).isEqualTo(413);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("params").get("max").asLong()).isEqualTo(TERMS_MAX_BYTES);
    }

    private static HttpServletRequest chunkedRequest(byte[] payload, String requestId) {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/api/users/by-emails");
        raw.setContent(payload);
        if (requestId != null) {
            raw.addHeader("X-Request-Id", requestId);
        }
        return new HttpServletRequestWrapper(raw) {
            @Override
            public int getContentLength() {
                return -1;
            }

            @Override
            public long getContentLengthLong() {
                return -1L;
            }

            @Override
            public String getHeader(String name) {
                if ("Content-Length".equalsIgnoreCase(name)) {
                    return null;
                }
                return super.getHeader(name);
            }
        };
    }

    @Test
    void the_evidence_uploads_have_a_larger_limit_and_no_other_post_does() throws Exception {
        RequestBodyLimitFilter withEvidence = new RequestBodyLimitFilter(MAX_BYTES, TERMS_MAX_BYTES, "/api/users",
                writer, 2 * TERMS_MAX_BYTES);
        byte[] payload = new byte[TERMS_MAX_BYTES + 1];
        Arrays.fill(payload, (byte) 'e');

        MockHttpServletRequest evidence = new MockHttpServletRequest("POST", "/api/users/me/data-requests/evidence");
        evidence.setContent(payload);
        MockHttpServletResponse accepted = new MockHttpServletResponse();
        AtomicBoolean reached = new AtomicBoolean(false);
        withEvidence.doFilter(evidence, accepted, (req, res) -> reached.set(true));

        MockHttpServletRequest other = new MockHttpServletRequest("POST", "/api/users/me/data-requests");
        other.setContent(payload);
        MockHttpServletResponse refused = new MockHttpServletResponse();
        withEvidence.doFilter(other, refused, (req, res) -> { });

        assertThat(reached.get()).isTrue();
        assertThat(accepted.getStatus()).isEqualTo(200);
        assertThat(refused.getStatus()).isEqualTo(413);
    }
}
