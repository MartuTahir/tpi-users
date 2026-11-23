package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.RecordingServiceTokenProvider;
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

    private static final java.util.UUID COHORT_ID =
            java.util.UUID.fromString("0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60");

    private HttpServer server;
    private CourseRosterClient client;

    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger delayMillis = new AtomicInteger(0);
    private final AtomicReference<URI> requestUri = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestId = new AtomicReference<>();
    private final AtomicReference<String> traceparent = new AtomicReference<>();
    private final RecordingServiceTokenProvider tokens = new RecordingServiceTokenProvider();
    private final AtomicReference<String> responseBody = new AtomicReference<>(
            "{\"course_cohort_id\":\"0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60\","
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
        return new CourseRosterClient(tokens, props);
    }

    @Test
    void a_200_means_the_email_is_on_the_roster() {
        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.MEMBER);
    }

    @Test
    void Courses_response_organization_id_is_captured_as_the_trusted_source() {
        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).organizationId())
                .isEqualTo(TUP_ID);
    }

    @Test
    void Courses_response_course_cohort_id_is_captured() {
        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).courseCohortId())
                .isEqualTo(COHORT_ID);
    }

    @Test
    void a_200_without_course_cohort_id_stays_a_member_without_cohort() {
        responseBody.set("{\"member\":true,\"organization_id\":\"" + TUP_ID + "\"}");

        CourseRosterCheck result = client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID);

        assertThat(result.membership()).isEqualTo(RosterMembership.MEMBER);
        assertThat(result.courseCohortId()).isNull();
        assertThat(result.membershipIn(TUP_ID)).isEqualTo(RosterMembership.MEMBER);
        assertThat(result.membershipInCohort(COHORT_ID)).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_200_with_a_malformed_course_cohort_id_has_no_cohort() {
        responseBody.set("{\"member\":true,\"organization_id\":\"" + TUP_ID
                + "\",\"course_cohort_id\":\"not-a-uuid\"}");

        CourseRosterCheck result = client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID);

        assertThat(result.membership()).isEqualTo(RosterMembership.MEMBER);
        assertThat(result.courseCohortId()).isNull();
    }

    @Test
    void a_200_without_organization_is_a_contract_error_and_not_a_member() {
        responseBody.set("{\"member\":true}");

        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).membership())
                .isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_200_with_a_malformed_organization_is_a_contract_error_and_not_a_member() {
        responseBody.set("{\"member\":true,\"organization_id\":\"not-a-uuid\"}");

        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID).membership())
                .isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_member_of_another_organization_is_not_a_member_here() {
        java.util.UUID other = java.util.UUID.fromString("00000000-0000-4000-8000-000000000002");

        assertThat(client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", other).membershipIn(other))
                .isEqualTo(RosterMembership.NOT_MEMBER);
    }

    @Test
    void a_404_means_the_email_is_not_on_the_roster() {
        status.set(404);

        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.NOT_MEMBER);
    }

    @Test
    void a_5xx_means_Courses_is_unavailable() {
        status.set(503);

        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_403_is_not_read_as_not_member() {
        // A scope or audience problem is ours, not the student's: it must not
        // look like "not on the roster".
        status.set(403);

        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_slow_answer_is_cut_by_the_timeout() {
        delayMillis.set(1_500);

        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void an_unreachable_gateway_means_unavailable() {
        server.stop(0);

        assertThat(check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void a_failure_signing_the_service_token_means_unavailable() {
        CourseClientProperties props = new CourseClientProperties(
                "http://localhost:" + server.getAddress().getPort(), PATH, "course-service",
                "course.enrollment.read", Duration.ofMillis(500));
        RecordingServiceTokenProvider broken = new RecordingServiceTokenProvider();
        broken.failure = new IllegalStateException("signing key unavailable");
        CourseRosterClient failing = new CourseRosterClient(broken, props);

        assertThat(check(failing, "K7M2P9QX4R", "ana@frc.utn.edu.ar")).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void the_call_carries_the_service_token_for_Courses() {
        check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(tokens.request.get()).isEqualTo("course-service course.enrollment.read");
        assertThat(authorization.get()).isEqualTo("Bearer svc-token");
    }

    @Test
    void the_lookup_carries_the_roster_fields_the_organization_and_an_encoded_email() {
        check(client, "K7M2P9QX4R", "ana+test@frc.utn.edu.ar");

        String query = requestUri.get().getRawQuery();
        assertThat(query).contains("invitationCode=K7M2P9QX4R");
        assertThat(query).contains("organization_id=" + TUP_ID);
        assertThat(query).doesNotContain("ana+test");
        assertThat(URLDecoder.decode(query, StandardCharsets.UTF_8)).contains("email=ana+test@frc.utn.edu.ar");
    }

    @Test
    void a_scoped_lookup_sends_the_organization_id_required_by_Courses() {
        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID);

        assertThat(requestUri.get().getRawQuery()).contains("organization_id=" + TUP_ID);
    }

    @Test
    void the_service_token_carries_the_organization_sent_in_the_query() {
        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", TUP_ID);

        assertThat(tokens.organization.get()).isEqualTo(TUP_ID);
        assertThat(requestUri.get().getRawQuery()).contains("organization_id=" + tokens.organization.get());
    }

    @Test
    void the_token_organization_follows_each_lookup_organization() {
        java.util.UUID other = java.util.UUID.fromString("00000000-0000-4000-8000-000000000002");

        client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", other);

        assertThat(tokens.organization.get()).isEqualTo(other);
        assertThat(requestUri.get().getRawQuery()).contains("organization_id=" + other);
    }

    @Test
    void a_lookup_without_an_organization_fails_explicitly_and_asks_for_no_token() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> client.checkScoped("K7M2P9QX4R", "ana@frc.utn.edu.ar", null))
                .isInstanceOf(NullPointerException.class);
        assertThat(tokens.request.get()).isNull();
    }

    @Test
    void the_incoming_request_id_is_forwarded() {
        MDC.put("requestId", "req-123");

        check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(requestId.get()).isEqualTo("req-123");
    }

    @Test
    void the_incoming_traceparent_is_forwarded_to_Courses() {
        String incoming = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        MDC.put("traceparent", incoming);

        check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(traceparent.get()).isEqualTo(incoming);
    }

    @Test
    void a_request_id_is_generated_when_there_is_none() {
        check(client, "K7M2P9QX4R", "ana@frc.utn.edu.ar");

        assertThat(requestId.get()).isNotBlank();
        assertThat(traceparent.get()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceparent")).isNull();
    }

    private static RosterMembership check(CourseRosterClient roster, String code, String email) {
        return roster.checkScoped(code, email, TUP_ID).membership();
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
