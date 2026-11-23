package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import java.util.UUID;

/**
 * Membership result and source organization returned by Courses.
 * @param membership roster membership result
 * @param organizationId organization Courses reported; present exactly when the email is a member
 * @param courseCohortId cohort Courses reported; present exactly when the email is a member
 */
@SuppressWarnings("PMD.CommentSize")
public record CourseRosterCheck(RosterMembership membership, UUID organizationId, UUID courseCohortId) {

    /**
     * Retains the original constructor for consumers that only need organization membership.
     * @param result roster membership result
     * @param sourceOrganizationId organization Courses reported
     */
    public CourseRosterCheck(RosterMembership result, UUID sourceOrganizationId) {
        this(result, sourceOrganizationId, null);
    }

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
}
