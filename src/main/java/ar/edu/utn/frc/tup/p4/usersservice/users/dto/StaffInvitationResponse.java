package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record StaffInvitationResponse(String id, String state,
        @JsonProperty("expires_at") Instant expiresAt) { }
