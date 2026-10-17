package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * What an account may do right now. The same shape serves the internal
 * endpoint a service asks and the capabilities the frontend shows.
 *
 * @param userId the account
 * @param organizationId its organization, null for a platform account
 * @param version the version of this result, which advances when it changes
 * @param permissions the effective permission codes, sorted
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record EffectivePermissionsResponse(
        @JsonProperty("user_id") String userId,
        @JsonProperty("organization_id") String organizationId,
        @JsonProperty("version") long version,
        @JsonProperty("permissions") List<String> permissions) { }
