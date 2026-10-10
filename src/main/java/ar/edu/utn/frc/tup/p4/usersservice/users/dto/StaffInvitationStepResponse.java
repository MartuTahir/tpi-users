package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Next screen after a staff-invitation step. {@code expiresIn} is present only
 * when this step opened a session; the tokens themselves travel in cookies.
 *
 * @param nextStep where the front should go
 * @param expiresIn access-token lifetime in seconds, when a session was issued
 */
public record StaffInvitationStepResponse(
        @JsonProperty("next_step") String nextStep,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("expires_in") Long expiresIn) {

    /**
     * A step that does not open a session.
     *
     * @param step where the front should go
     */
    public StaffInvitationStepResponse(String step) {
        this(step, null);
    }
}
