package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real adapter against a local HTTP server standing in for the gateway,
 * the same way GithubProviderClientTest stands in for github.com.
 */
class CourseRosterClientTest {

    private static final String PATH = "/api/course/course-cohorts/roster-membership";
    private static final java.util.UUID TUP_ID =
            java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private HttpServer server;
    private CourseRosterClient client;

    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger delayMillis = new AtomicInteger(0);
    private final AtomicReference<URI> requestUri = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestId = new AtomicReference<>();
    private final AtomicReference<String> traceparent = new AtomicReference<>();
    private final AtomicReference<String> tokenRequest = new AtomicReference<>();
    private final AtomicReference<String> responseBody = new AtomicReference<>(
            "{\"courseCohortId\":\"0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60\","
                    + "\"email\":\"ana@frc.utn.edu.ar\",\"member\":true,"
                    + "\"organization_id\":\"00000000-0000-4000-8000-000000000001\"}");

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext(PATH, ex -> {
            requestUri.set(ex.getRequestURI());
            authorization.set(ex.getRequestHeaders().getFirst("Authorization"));
            requestId.set(ex.getRequestHeaders().getFirst("X-Request-Id"));
            traceparent.set(ex.getRequestHeaders().getFirst("traceparent"));
            sleep(delayMillis.get());
            respond(ex, status.get(), status.get() == 200 ? responseBody.get()
                    : "{\"status\":" + status.get() + ",\"code\":\"X\",\"message\":\"x\"}");
        });
        server.start();
        client = clientAgainst("http://localhost:" + server.getAddress().getPort(), Duration.ofMillis(500));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        MDC.clear();
    }

    private CourseRosterClient clientAgainst(String baseUrl, Duration timeout) {
        CourseClientProperties props = new CourseClientProperties(
                baseUrl, PATH, "course-service", "course.enrollment.read", timeout);
        return new CourseRosterClient((audience, scopes) -> {
            tokenRequest.set(audience + " " + String.join(",", scopes));
            return "svc-token";
        }, props, new CourseOriginProperties(TUP_ID));
    }

    @Test
    void a_200_means_the_email_is_on_the_roster() {
        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.MEMBER);
    }

    @Test
    void Courses_response_organization_id_is_captured_as_the_trusted_source() {
        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).organizationId())
                .isEqualTo(TUP_ID);
    }

    @Test
    void a_200_without_organization_keeps_the_source_absent_for_the_caller_to_validate() {
        responseBody.set("{\"member\":true}");

        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).organizationId()).isNull();
    }

    @Test
    void a_404_means_the_email_is_not_on_the_roster() {
        status.set(404);

        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.NOT_MEMBER);
    }

    @Test
    void a_5xx_means_Courses_is_unavailable() {
        status.set(503);

        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_403_is_not_read_as_not_member() {
        // A scope or audience problem is ours, not the student's: it must not
        // look like "not on the roster".
        status.set(403);

        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_slow_answer_is_cut_by_the_timeout() {
        delayMillis.set(1_500);

        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void an_unreachable_gateway_means_unavailable() {
        server.stop(0);

        assertThat(client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_failure_signing_the_service_token_means_unavailable() {
        CourseClientProperties props = new CourseClientProperties(
                "http://localhost:" + server.getAddress().getPort(), PATH, "course-service",
                "course.enrollment.read", Duration.ofMillis(500));
        CourseRosterClient failing = new CourseRosterClient((audience, scopes) -> {
            throw new IllegalStateException("signing key unavailable");
        }, props, new CourseOriginProperties(TUP_ID));

        assertThat(failing.check("K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void the_call_carries_the_service_token_for_Courses() {
        client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(tokenRequest.get()).isEqualTo("course-service course.enrollment.read");
        assertThat(authorization.get()).isEqualTo("Bearer svc-token");
    }

    @Test
    void an_unscoped_lookup_carries_only_the_roster_fields_and_an_encoded_email() {
        client.check("K7M2P9QX4R", "ana+test@frc.utn.edu.ar");

        String query = requestUri.get().getRawQuery();
        assertThat(query).contains("invitationCode=K7M2P9QX4R");
        assertThat(query).doesNotContain("organization_id");
        assertThat(query).doesNotContain("ana+test");
        assertThat(URLDecoder.decode(query, StandardCharsets.UTF_8)).contains("email=ana+test@frc.utn.edu.ar");
    }

    @Test
    void a_scoped_lookup_sends_the_organization_id_required_by_Courses() {
        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID);

        assertThat(requestUri.get().getRawQuery()).contains("organization_id=" + TUP_ID);
    }

    @Test
    void the_incoming_request_id_is_forwarded() {
        MDC.put("requestId", "req-123");

        client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(requestId.get()).isEqualTo("req-123");
    }

    @Test
    void the_incoming_traceparent_is_forwarded_to_Courses() {
        String incoming = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        MDC.put("traceparent", incoming);

        client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(traceparent.get()).isEqualTo(incoming);
    }

    @Test
    void a_request_id_is_generated_when_there_is_none() {
        client.check("K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(requestId.get()).isNotBlank();
        assertThat(traceparent.get()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceparent")).isNull();
    }

    private static void respond(HttpExchange ex, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sleep(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
