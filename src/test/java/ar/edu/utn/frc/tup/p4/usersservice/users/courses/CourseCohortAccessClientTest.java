package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseCohortAccessClient.Access;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CourseCohortAccessClientTest {

    private static final UUID ORG = UUID.randomUUID();
    private static final UUID COHORT = UUID.randomUUID();
    private static final UUID PERSON = UUID.randomUUID();

    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> requestedPath = new AtomicReference<>();
    private final AtomicReference<Set<String>> requestedScopes = new AtomicReference<>();
    private HttpServer server;
    private CourseCohortAccessClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPath.set(exchange.getRequestURI().toString());
            byte[] payload = String.valueOf(body.get()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        ServiceTokenProvider tokens = new ServiceTokenProvider() {
            @Override
            public String tokenFor(String audience, Set<String> scopes) {
                throw new AssertionError("an organization is always required");
            }

            @Override
            public String tokenFor(String audience, Set<String> scopes, UUID organizationId) {
                requestedScopes.set(scopes);
                return "token";
            }
        };
        client = new CourseCohortAccessClient(tokens, new CourseClientProperties(
                "http://127.0.0.1:" + server.getAddress().getPort(), "/unused", "course-service",
                "course.enrollment.read", Duration.ofSeconds(1)));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void anActiveTeachingAssignmentIsAllowed() {
        body.set(teaching(true, COHORT));

        assertThat(client.teaches(ORG, COHORT, PERSON)).isEqualTo(Access.ALLOWED);
        assertThat(requestedPath.get()).contains("/teaching-memberships/" + PERSON)
                .contains("organization_id=" + ORG);
        assertThat(requestedScopes.get()).containsExactly("course.teaching-membership.read");
    }

    @Test
    void anInactiveOrForeignCohortAssignmentIsDenied() {
        body.set(teaching(false, COHORT));
        assertThat(client.teaches(ORG, COHORT, PERSON)).isEqualTo(Access.DENIED);

        body.set(teaching(true, UUID.randomUUID()));
        assertThat(client.teaches(ORG, COHORT, PERSON)).isEqualTo(Access.DENIED);
    }

    @Test
    void aStudentMembershipIsAllowedAndAProfessorOneIsNot() {
        body.set(membership("STUDENT", true));
        assertThat(client.studies(ORG, COHORT, PERSON)).isEqualTo(Access.ALLOWED);
        assertThat(requestedPath.get()).contains("/membership?user_id=" + PERSON);
        assertThat(requestedScopes.get()).containsExactly("course.enrollment.read");

        body.set(membership("PROFESSOR", true));
        assertThat(client.studies(ORG, COHORT, PERSON)).isEqualTo(Access.DENIED);

        body.set(membership("STUDENT", false));
        assertThat(client.studies(ORG, COHORT, PERSON)).isEqualTo(Access.DENIED);
    }

    @Test
    void aNotFoundIsDeniedAndAnyOtherFailureIsUnavailable() {
        status.set(404);
        body.set("{}");
        assertThat(client.teaches(ORG, COHORT, PERSON)).isEqualTo(Access.DENIED);

        status.set(500);
        assertThat(client.teaches(ORG, COHORT, PERSON)).isEqualTo(Access.UNAVAILABLE);
        assertThat(client.studies(ORG, COHORT, PERSON)).isEqualTo(Access.UNAVAILABLE);
    }

    @Test
    void withoutAnOrganizationNothingIsAskedAndNothingIsAllowed() {
        assertThat(client.teaches(null, COHORT, PERSON)).isEqualTo(Access.DENIED);
        assertThat(client.studies(null, COHORT, PERSON)).isEqualTo(Access.DENIED);
        assertThat(requestedPath.get()).isNull();
    }

    private static String teaching(boolean active, UUID cohort) {
        return "{\"course_cohort_id\":\"" + cohort + "\",\"user_id\":\"" + PERSON + "\",\"active\":" + active + "}";
    }

    private static String membership(String role, boolean canRead) {
        return "{\"course_cohort_id\":\"" + COHORT + "\",\"role\":\"" + role + "\",\"can_read\":" + canRead
                + ",\"can_write\":false}";
    }
}
