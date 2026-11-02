package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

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

/** Uses the existing sanctioned Users M2M provider, through the gateway. */
@Component
@SuppressWarnings("PMD.CommentSize")
public class CourseNoteMembershipClient implements NoteMembershipClient {
    /** A single check cannot pin the feed beyond half a second. */
    private static final Duration TIMEOUT = Duration.ofMillis(500);
    /** Existing outbound token port. */
    private final ServiceTokenProvider tokens;
    /** Existing gateway URL and destination audience. */
    private final CourseClientProperties properties;
    /** Time-bounded transport. */
    private final RestClient rest;

    /** @param provider existing service token provider
     * @param configuration existing gateway configuration
     */
    @Autowired
    public CourseNoteMembershipClient(ServiceTokenProvider provider, CourseClientProperties configuration) {
        this(provider, configuration, transport());
    }

    /** @param provider existing service token provider
     * @param configuration gateway configuration
     * @param client transport, replaceable in contract tests
     */
    CourseNoteMembershipClient(ServiceTokenProvider provider, CourseClientProperties configuration, RestClient client) {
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

    /** @param organization organization of the person's account; without one no call is made
     * @param cohort candidate cohort
     * @param person individual being verified, including the requester
     * @return fail-closed authority result
     */
    @Override
    public Access check(UUID organization, UUID cohort, UUID person) {
        if (organization == null) {
            return Access.DENIED;
        }
        try {
            return rest.get().uri(properties.baseUrl()
                            + "/api/course/course-cohorts/{cohort}/membership?user_id={person}&organization_id={organization}",
                            cohort, person, organization)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer "
                            + tokens.tokenFor(properties.audience(), Set.of("course.enrollment.read"), organization))
                    .exchange((request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            return eligible(cohort, response.bodyTo(JsonNode.class));
                        }
                        return response.getStatusCode() == HttpStatus.NOT_FOUND ? Access.DENIED : Access.UNAVAILABLE;
                    });
        } catch (RuntimeException exception) {
            // No response body, identity, token or exception message is logged.
            return Access.UNAVAILABLE;
        }
    }

    private Access eligible(UUID cohort, JsonNode body) {
        if (body == null || !body.path("can_read").isBoolean() || !body.path("can_write").isBoolean()) {
            return Access.UNAVAILABLE;
        }
        if (!cohort.toString().equals(body.path("course_cohort_id").asString())
                || !"ACTIVE".equals(body.path("cohort_status").asString()) || !body.path("can_read").asBoolean()) {
            return Access.DENIED;
        }
        String role = body.path("role").asString();
        return "STUDENT".equals(role) || "PROFESSOR".equals(role) && body.path("can_write").asBoolean()
                ? Access.ALLOWED : Access.DENIED;
    }
}
