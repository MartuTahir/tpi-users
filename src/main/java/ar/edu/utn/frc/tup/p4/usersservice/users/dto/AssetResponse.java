package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** A stored asset.
 *
 * @param hash lower-case SHA-256 hash
 * @param size stored byte count
 * @param contentType detected media type
 */
public record AssetResponse(String hash, long size,
                            @JsonProperty("content_type") String contentType) { }
