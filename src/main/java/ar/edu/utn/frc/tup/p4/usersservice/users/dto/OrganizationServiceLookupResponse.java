package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Minimal organization identity for a service caller.
 * @param id organization id
 * @param slug public slug
 * @param name organization name
 * @param displayName name shown to users
 * @param status ACTIVE or SUSPENDED */
public record OrganizationServiceLookupResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("slug") String slug,
        @JsonProperty("name") String name,
        @JsonProperty("display_name") String displayName,
        @JsonProperty("status") String status) { }
