package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.util.UUID;

/** Temporary Courses origin while its events omit ownership.
 * @param courseOriginOrganizationId trusted temporary organization id
 */
@ConfigurationProperties(prefix = "users.organizations")
public record CourseOriginProperties(
        @Name("course-origin-organization-id")
        @DefaultValue("00000000-0000-4000-8000-000000000001") UUID courseOriginOrganizationId) {

    /** Resolves a request's source with a TUP-only fallback.
     * @param reportedOrganizationId reported source, if present
     * @param requestedOrganizationId account's organization
     * @return trusted source, or null
     */
    public UUID resolveRequest(UUID reportedOrganizationId, UUID requestedOrganizationId) {
        if (reportedOrganizationId != null) {
            return reportedOrganizationId;
        }
        return courseOriginOrganizationId != null && courseOriginOrganizationId.equals(requestedOrganizationId)
                ? courseOriginOrganizationId : null;
    }

    /**
     * Resolves a contextual Courses event using its reported source. The
     * temporary origin is a TUP-only compatibility path while the producer is
     * being upgraded.
     *
     * @param reportedOrganizationId organization from the event payload/envelope
     * @return the explicit source or the configured temporary TUP source
     */
    public UUID resolveEvent(UUID reportedOrganizationId) {
        return reportedOrganizationId == null ? courseOriginOrganizationId : reportedOrganizationId;
    }
}
