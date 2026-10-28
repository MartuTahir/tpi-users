package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.Set;
import java.util.UUID;

/**
 * Asks Courses whether an email is on the roster behind an invitation code,
 * through the gateway and with this service's own token. Scoped lookups send
 * the trusted organization as {@code organization_id}. Never throws: any
 * answer other than 200 or 404 is {@link RosterMembership#UNAVAILABLE}, and the
 * caller falls back to the asynchronous STUDENT_REGISTERED path.
 */
@Component
public class CourseRosterClient {

    /** Logs failed lookups, never the email or the token. */
    private static final Logger LOG = LoggerFactory.getLogger(CourseRosterClient.class);

    /** Courses found the email on the roster. */
    private static final int HTTP_OK = 200;

    /** Courses did not find the code, or the email on its roster. */
    private static final int HTTP_NOT_FOUND = 404;

    /** MDC key RequestLogFilter stores the incoming request id under. */
    private static final String MDC_REQUEST_ID = "requestId";

    /** Supplies the service token for Courses. */
    private final ServiceTokenProvider serviceTokens;

    /** Gateway URL, path, audience, scope and timeout. */
    private final CourseClientProperties props;

    /** Temporary TUP-only compatibility source for replies without an origin. */
    private final CourseOriginProperties courseOrigin;

    /** Reads the optional organization_id in a Courses response. */
    private final ObjectMapper mapper = new ObjectMapper();

    /** HTTP client bound to the configured timeout. */
    private final RestClient rest;

    /**
     * Creates the client.
     *
     * @param serviceTokenProvider supplies the service token for Courses
     * @param properties gateway URL, path, audience, scope and timeout
     * @param originProperties temporary trusted organization source
     */
    public CourseRosterClient(ServiceTokenProvider serviceTokenProvider, CourseClientProperties properties,
                              CourseOriginProperties originProperties) {
        this.serviceTokens = serviceTokenProvider;
        this.props = properties;
        this.courseOrigin = originProperties;
        // Both timeouts: this runs on the Tomcat worker serving /activate, so a
        // gateway that accepts the connection and goes quiet must not pin it.
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.timeout()).build());
        factory.setReadTimeout(properties.timeout());
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * Looks the email up on the roster behind the invitation code.
     *
     * @param invitationCode the code the student registered with
     * @param email the student's institutional email
     * @return whether the email is on the roster, or UNAVAILABLE if
     *         Courses did not answer
     */
    public RosterMembership check(String invitationCode, String email) {
        return checkScoped(invitationCode, email, null).membership();
    }

    /** Looks up a roster with trusted context and captures an optional source id.
     * @param invitationCode the code the student registered with
     * @param email the student's institutional email
     * @param organizationId trusted organization scope; never request data
     * @return membership and an organization id when Courses supplied it
     */
    public CourseRosterCheck checkScoped(String invitationCode, String email, UUID organizationId) {
        UriComponentsBuilder uriBuilder = UriComponentsBuilder
                .fromUriString(props.baseUrl() + props.rosterMembershipPath())
                // Template variables, not literal values: only expanded
                // variables are strictly encoded, and a literal '+' left in the
                // query is read back by Courses as a space.
                .queryParam("invitationCode", "{invitationCode}")
                .queryParam("email", "{email}");
        if (organizationId != null) {
            uriBuilder.queryParam("organization_id", organizationId.toString());
        }
        URI uri = uriBuilder.encode().buildAndExpand(invitationCode, email).toUri();
        try (MDCTraceContext.Scope ignored = MDCTraceContext.open(MDC.get("traceparent"), requestId())) {
            return rest.get()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION,
                            "Bearer " + serviceTokens.tokenFor(props.audience(), Set.of(props.scope())))
                    .header(IdentityHeaders.REQUEST_ID, MDCTraceContext.requestId())
                    .header("traceparent", MDCTraceContext.traceparent())
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == HTTP_NOT_FOUND) {
                            return new CourseRosterCheck(RosterMembership.NOT_MEMBER, null);
                        }
                        if (status != HTTP_OK) {
                            LOG.warn("COURSE_ROSTER_LOOKUP_FAILED status={}", status);
                            return new CourseRosterCheck(RosterMembership.UNAVAILABLE, null);
                        }
                        return new CourseRosterCheck(RosterMembership.MEMBER,
                                organizationId(response.getBody().readAllBytes()));
                    });
        } catch (RuntimeException exception) {
            LOG.warn("COURSE_ROSTER_LOOKUP_FAILED cause={}", exception.getClass().getSimpleName());
            return new CourseRosterCheck(RosterMembership.UNAVAILABLE, null);
        }
    }

    /** Resolves response context under the TUP-only compatibility rule.
     * @param reportedOrganizationId origin returned by Courses
     * @param requestedOrganizationId organization requested by the caller
     * @return the trusted origin, or null if no valid context exists
     */
    public UUID resolveRequestOrganization(UUID reportedOrganizationId, UUID requestedOrganizationId) {
        return courseOrigin.resolveRequest(reportedOrganizationId, requestedOrganizationId);
    }

    private UUID organizationId(byte[] body) {
        try {
            JsonNode response = mapper.readTree(body);
            if (response == null || !response.hasNonNull("organization_id")) {
                return null;
            }
            return UUID.fromString(response.path("organization_id").asText());
        } catch (java.io.IOException | IllegalArgumentException malformed) {
            throw new IllegalStateException("Courses returned an invalid organization_id", malformed);
        }
    }

    private static String requestId() {
        String incoming = MDC.get(MDC_REQUEST_ID);
        return incoming != null ? incoming : UUID.randomUUID().toString();
    }
}
