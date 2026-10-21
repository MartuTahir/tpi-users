package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

// What the invitation page shows before any form is submitted:
// the invited address, the course and cohort it belongs to,
// the kind (NEW, EXISTING or RESUME) and the next screen
// to open (REGISTER, OTP or REDEEM).
public record InvitationPeekResponse(
        String kind,
        String email,
        @JsonProperty("course_name") String courseName,
        @JsonProperty("course_cohort_id") UUID courseCohortId,
        @JsonProperty("next_step") String nextStep) {
}
