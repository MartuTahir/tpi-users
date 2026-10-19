package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Safe identity summary for the account whose access is being reviewed.
 * @param displayName account's first and last names
 * @param email primary email, omitted when the actor cannot see it
 * @param role account role label
 * @param status account lifecycle status
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccessAccountResponse(
        @JsonProperty("display_name") String displayName,
        String email,
        String role,
        String status) { }
