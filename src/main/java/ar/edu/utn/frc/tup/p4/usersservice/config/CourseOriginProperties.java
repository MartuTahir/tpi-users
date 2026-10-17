package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.util.UUID;

/**
 * Temporary server-side source for course ownership while Courses omits it.
 * @param courseOriginOrganizationId trusted temporary organization id
 */
@ConfigurationProperties(prefix = "users.organizations")
public record CourseOriginProperties(
        @Name("course-origin-organization-id")
        @DefaultValue("00000000-0000-4000-8000-000000000001") UUID courseOriginOrganizationId) {

    /**
     * Uses the organization supplied by a trusted Courses event when present.
     * Until Courses publishes that field, the configured TUP UUID is used.
     *
     * @param eventOrganizationId organization id from Courses, when available
     * @return the trusted source organization id
     */
    public UUID resolve(UUID eventOrganizationId) {
        return eventOrganizationId == null ? courseOriginOrganizationId : eventOrganizationId;
    }
}
