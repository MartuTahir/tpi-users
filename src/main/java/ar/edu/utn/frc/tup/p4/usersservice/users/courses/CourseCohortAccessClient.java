package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * Asks Courses, the authority on cohorts, who teaches and who studies in one. It answers the two
 * questions behind a professor reading a student's profile, through the gateway and with this
 * service's own token. Every failure is fail-closed: anything other than a clear 200 or 404 is
 * {@link Access#UNAVAILABLE}, and the caller never treats that as permission.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class CourseCohortAccessClient {
    /** Fail-closed result of one membership check. */
    public enum Access {
        /** Courses confirmed the relation. */
        ALLOWED,
        /** Courses confirmed there is no such relation. */
        DENIED,
        /** No usable answer from Courses. */
        UNAVAILABLE
    }

    /** One check cannot hold a request for more than this. */
    private static final Duration TIMEOUT = Duration.ofMillis(1500);
    /** Teaching assignment of a person in a cohort. */
    private static final String TEACHING_PATH =
            "/api/course/course-cohorts/{cohort}/teaching-memberships/{person}?organization_id={organization}";
    /** Membership of a person in a cohort. */
    private static final String MEMBERSHIP_PATH =
            "/api/course/course-cohorts/{cohort}/membership?user_id={person}&organization_id={organization}";
    /** Scope Courses requires on the teaching assignment lookup. */
    private static final String TEACHING_SCOPE = "course.teaching-membership.read";
    /** Scope Courses requires on the membership lookup. */
    private static final String ENROLLMENT_SCOPE = "course.enrollment.read";

    /** Outbound token port. */
    private final ServiceTokenProvider tokens;
    /** Gateway URL and destination audience. */
    private final CourseClientProperties properties;
    /** Time-bounded transport. */
    private final RestClient rest;

    /** @param provider service token provider
     * @param configuration gateway configuration
     */
    @Autowired
    public CourseCohortAccessClient(ServiceTokenProvider provider, CourseClientProperties configuration) {
        this(provider, configuration, transport());
    }

    /** @param provider service token provider
     * @param configuration gateway configuration
     * @param client transport, replaceable in tests
     */
    CourseCohortAccessClient(ServiceTokenProvider provider, CourseClientProperties configuration, RestClient client) {
        this.tokens = provider;
        this.properties = configuration;
        this.rest = client;
    }

    private static RestClient transport() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        return RestClient.builder().requestFactory(factory).build();
    }

    /** @param organization organization that owns both accounts
     * @param cohort cohort the person claims to teach
     * @param person the claimed teacher
     * @return ALLOWED only for an active teaching assignment
     */
    public Access teaches(UUID organization, UUID cohort, UUID person) {
        return ask(TEACHING_PATH, TEACHING_SCOPE, organization, cohort, person, body ->
                body.path("active").isBoolean() && body.path("active").asBoolean()
                        && cohort.toString().equals(body.path("course_cohort_id").asString()));
    }

    /** @param organization organization that owns both accounts
     * @param cohort cohort the person claims to be enrolled in
     * @param person the claimed student
     * @return ALLOWED only for a readable STUDENT membership in that cohort
     */
    public Access studies(UUID organization, UUID cohort, UUID person) {
        return ask(MEMBERSHIP_PATH, ENROLLMENT_SCOPE, organization, cohort, person, body ->
                body.path("can_read").isBoolean() && body.path("can_read").asBoolean()
                        && "STUDENT".equals(body.path("role").asString())
                        && cohort.toString().equals(body.path("course_cohort_id").asString()));
    }

    private Access ask(String path, String scope, UUID organization, UUID cohort, UUID person,
                       java.util.function.Predicate<JsonNode> accepted) {
        if (organization == null) {
            return Access.DENIED;
        }
        try {
            return rest.get().uri(properties.baseUrl() + path, cohort, person, organization)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer "
                            + tokens.tokenFor(properties.audience(), Set.of(scope), organization))
                    .exchange((request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            JsonNode body = response.bodyTo(JsonNode.class);
                            return body != null && accepted.test(body) ? Access.ALLOWED : Access.DENIED;
                        }
                        return response.getStatusCode() == HttpStatus.NOT_FOUND ? Access.DENIED : Access.UNAVAILABLE;
                    });
        } catch (RuntimeException exception) {
            // No response body, identity, token or exception message is logged.
            return Access.UNAVAILABLE;
        }
    }
}
