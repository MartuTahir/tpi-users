package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * What the invitation page shows before any form is submitted.
 *
 * @param kind NEW, EXISTING or RESUME, re-classified when the link is opened
 * @param email the invited address, so the page can show it
 * @param courseName name of the course the invitation belongs to
 * @param courseCohortId id of the cohort the invitation belongs to
 * @param nextStep REGISTER, OTP or REDEEM: the screen the front should open
 */
@SuppressWarnings("PMD.CommentSize")
public record InvitationPeekResponse(
        String kind,
        String email,
        @JsonProperty("course_name") String courseName,
        @JsonProperty("course_cohort_id") UUID courseCohortId,
        @JsonProperty("next_step") String nextStep) {
}
