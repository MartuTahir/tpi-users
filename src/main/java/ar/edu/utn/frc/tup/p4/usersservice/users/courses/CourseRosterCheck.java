package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import java.util.UUID;

/**
 * Membership result, source organization and source cohort returned by Courses.
 * @param membership roster membership result
 * @param organizationId organization Courses reported; present exactly when the email is a member
 * @param courseCohortId cohort that owns the code, as Courses reported it; null when not a member
 *                       or when Courses did not name it
 */
@SuppressWarnings("PMD.CommentSize")
public record CourseRosterCheck(RosterMembership membership, UUID organizationId, UUID courseCohortId) {

    /**
     * The membership as seen from one organization: a member of another organization's roster is not a member here.
     * @param expectedOrganizationId organization the lookup was made for
     * @return the membership, downgraded to NOT_MEMBER when Courses reported a different organization
     */
    public RosterMembership membershipIn(UUID expectedOrganizationId) {
        if (membership == RosterMembership.MEMBER && !expectedOrganizationId.equals(organizationId)) {
            return RosterMembership.NOT_MEMBER;
        }
        return membership;
    }

    /**
     * The membership as seen from one invited cohort: the code must belong to that cohort.
     * A member reply that names no cohort is a contract error and fails closed as UNAVAILABLE.
     * @param expectedCohortId cohort the invitation was issued for
     * @return MEMBER only for the invited cohort; NOT_MEMBER for another cohort; UNAVAILABLE without cohort
     */
    public RosterMembership membershipInCohort(UUID expectedCohortId) {
        if (membership != RosterMembership.MEMBER) {
            return membership;
        }
        if (courseCohortId == null) {
            return RosterMembership.UNAVAILABLE;
        }
        return courseCohortId.equals(expectedCohortId) ? RosterMembership.MEMBER : RosterMembership.NOT_MEMBER;
    }
}
