package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record StaffInvitationPeekResponse(Role role,
        @JsonProperty("next_step") String nextStep,
        @JsonProperty("expires_at") Instant expiresAt) { }
