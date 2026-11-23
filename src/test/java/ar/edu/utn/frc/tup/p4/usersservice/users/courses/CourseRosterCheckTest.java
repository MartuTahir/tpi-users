package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cohort binding of a roster reply, without any HTTP or Spring.
 */
class CourseRosterCheckTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID INVITED = UUID.fromString("0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60");
    private static final UUID OTHER = UUID.fromString("1c7a4d3f-2e5b-4d9f-8a62-8b3e4f5c6d71");

    @Test
    void a_member_of_the_invited_cohort_is_a_member() {
        CourseRosterCheck check = new CourseRosterCheck(RosterMembership.MEMBER, ORG, INVITED);

        assertThat(check.membershipInCohort(INVITED)).isEqualTo(RosterMembership.MEMBER);
    }

    @Test
    void a_member_of_another_cohort_is_not_a_member() {
        CourseRosterCheck check = new CourseRosterCheck(RosterMembership.MEMBER, ORG, OTHER);

        assertThat(check.membershipInCohort(INVITED)).isEqualTo(RosterMembership.NOT_MEMBER);
    }

    @Test
    void a_member_reply_without_cohort_fails_closed() {
        CourseRosterCheck check = new CourseRosterCheck(RosterMembership.MEMBER, ORG, null);

        assertThat(check.membershipInCohort(INVITED)).isEqualTo(RosterMembership.UNAVAILABLE);
    }

    @Test
    void non_member_answers_pass_through() {
        assertThat(new CourseRosterCheck(RosterMembership.NOT_MEMBER, null, null).membershipInCohort(INVITED))
                .isEqualTo(RosterMembership.NOT_MEMBER);
        assertThat(new CourseRosterCheck(RosterMembership.UNAVAILABLE, null, null).membershipInCohort(INVITED))
                .isEqualTo(RosterMembership.UNAVAILABLE);
    }
}
