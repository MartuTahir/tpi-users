package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * What an account was given, before it is combined.
 *
 * @param userId the account
 * @param packs the packs it holds
 * @param extras permissions added to it, sorted
 * @param denials permissions denied to it, sorted
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record AccessResponse(
        @JsonProperty("user_id") String userId,
        @JsonProperty("packs") List<PackResponse> packs,
        @JsonProperty("extras") List<String> extras,
        @JsonProperty("denials") List<String> denials) { }
