package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import java.util.UUID;

/**
 * Membership result and optional source organization returned by Courses.
 * @param membership roster membership result
 * @param organizationId source id returned by Courses, when it is available
 */
public record CourseRosterCheck(RosterMembership membership, UUID organizationId) {

    /** Returns the Courses organization, or the request source when absent. */
    public UUID resolvedOrganizationId(UUID requestedOrganizationId) {
        return organizationId == null ? requestedOrganizationId : organizationId;
    }
}
