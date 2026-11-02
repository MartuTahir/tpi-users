package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.RecordingServiceTokenProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CourseNoteMembershipClientTest {
    private final UUID cohort = UUID.randomUUID();
    private final UUID person = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private HttpServer server;
    private CourseNoteMembershipClient client;
    private String body;
    private int status = 200;
    private long delay;
    private final AtomicReference<URI> uri = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final RecordingServiceTokenProvider tokens = new RecordingServiceTokenProvider();

    @BeforeEach
    void gatewayStub() throws Exception {
        body = membership(cohort, "ACTIVE", "STUDENT", true, false);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/course/course-cohorts/", exchange -> {
            uri.set(exchange.getRequestURI());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            try {
                Thread.sleep(delay);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, payload.length);
            try (var output = exchange.getResponseBody()) {
                output.write(payload);
            }
        });
        server.start();
        var properties = new CourseClientProperties("http://127.0.0.1:" + server.getAddress().getPort(),
                "/unused", "course-service", "course.enrollment.read", Duration.ofSeconds(3));
        client = new CourseNoteMembershipClient(tokens, properties);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void realHttpTransportUsesExistingAudienceScopeAndIndividualMembershipContract() {
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.ALLOWED);
        assertThat(uri.get().getPath()).isEqualTo("/api/course/course-cohorts/" + cohort + "/membership");
        assertThat(uri.get().getQuery()).isEqualTo("user_id=" + person + "&organization_id=" + organization);
        assertThat(authorization.get()).isEqualTo("Bearer svc-token");
        assertThat(tokens.request.get()).isEqualTo("course-service course.enrollment.read");
    }

    @Test
    void theServiceTokenCarriesTheOrganizationSentInTheQuery() {
        client.check(organization, cohort, person);

        assertThat(tokens.organization.get()).isEqualTo(organization);
        assertThat(uri.get().getQuery()).contains("organization_id=" + tokens.organization.get());
    }

    @Test
    void neverCallsCoursesWithoutAnOrganization() {
        uri.set(null);
        assertThat(client.check(null, cohort, person)).isEqualTo(NoteMembershipClient.Access.DENIED);
        assertThat(uri.get()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,STUDENT,true,false,true", "ACTIVE,PROFESSOR,true,true,true",
            "ACTIVE,PROFESSOR,true,false,false", "ACTIVE,PROFESSOR_READ_ONLY,true,false,false",
            "ACTIVE,GESTOR,true,true,false", "ACTIVE,STUDENT,false,false,false",
            "ARCHIVED,STUDENT,true,false,false", "DRAFT,STUDENT,true,false,false"})
    void deniesInactiveCohortsAndUnauthorizedRoles(String state, String role, boolean read, boolean write, boolean allowed) {
        body = membership(cohort, state, role, read, write);
        assertThat(client.check(organization, cohort, person)).isEqualTo(allowed
                ? NoteMembershipClient.Access.ALLOWED : NoteMembershipClient.Access.DENIED);
    }

    @Test
    void mismatchedCohortAndMissingFieldsCannotGrantAccess() {
        body = membership(UUID.randomUUID(), "ACTIVE", "STUDENT", true, false);
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.DENIED);
        body = "{}";
        assertThat(client.check(organization, cohort, person)).isNotEqualTo(NoteMembershipClient.Access.ALLOWED);
    }

    @Test
    void unavailableMalformedAndNotFoundAllFailClosed() {
        status = 503;
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.UNAVAILABLE);
        status = 403;
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.UNAVAILABLE);
        status = 404;
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.DENIED);
        status = 200;
        body = "not-json";
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.UNAVAILABLE);
    }

    @Test
    void slowAuthorityIsCutOffAndNeverGrantsAccess() {
        delay = 1500;
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.UNAVAILABLE);
    }

    @Test
    void malformedPermissionTypesAreUnavailableRatherThanCoercedIntoAuthority() {
        body = membership(cohort, "ACTIVE", "STUDENT", true, false).replace(":true", ":\"true\"");
        assertThat(client.check(organization, cohort, person)).isEqualTo(NoteMembershipClient.Access.UNAVAILABLE);
    }

    private String membership(UUID id, String state, String role, boolean read, boolean write) {
        return "{\"course_cohort_id\":\"" + id + "\",\"cohort_status\":\"" + state
                + "\",\"role\":\"" + role + "\",\"can_read\":" + read + ",\"can_write\":" + write + "}";
    }
}
