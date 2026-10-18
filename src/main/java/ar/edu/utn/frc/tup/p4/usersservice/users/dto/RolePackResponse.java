package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Factory pack that supplies a role label's baseline permissions.
 *
 * @param role role label
 * @param pack pack supplying its permissions
 */
public record RolePackResponse(
        @JsonProperty("role") String role,
        @JsonProperty("pack") PackResponse pack) { }
