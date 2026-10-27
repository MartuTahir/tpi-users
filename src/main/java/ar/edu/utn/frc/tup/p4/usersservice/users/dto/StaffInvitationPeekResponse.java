package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * What a staff invitation link shows before the form.
 *
 * @param role the role the invitation grants
 * @param nextStep {@code register} or {@code sign_in}
 * @param expiresAt when the invitation stops being valid
 * @param email the invited address, which the form shows read-only
 */
public record StaffInvitationPeekResponse(Role role,
        @JsonProperty("next_step") String nextStep,
        @JsonProperty("expires_at") Instant expiresAt,
        String email) { }
