package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * An administrator a staff member can contact from the chat (DEC-57).
 * People only, names only.
 * @param id the administrator's account id
 * @param firstNames the administrator's first names
 * @param lastNames the administrator's last names
 */
public record AdminContactResponse(String id,
                                   @JsonProperty("first_names") String firstNames,
                                   @JsonProperty("last_names") String lastNames) { }
