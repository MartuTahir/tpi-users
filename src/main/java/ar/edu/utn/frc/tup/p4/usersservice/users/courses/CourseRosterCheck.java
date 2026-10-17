package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import java.util.UUID;

/**
 * Membership result and optional source organization returned by Courses.
 * @param membership roster membership result
 * @param organizationId source id returned by Courses, when it is available
 */
public record CourseRosterCheck(RosterMembership membership, UUID organizationId) {

}
