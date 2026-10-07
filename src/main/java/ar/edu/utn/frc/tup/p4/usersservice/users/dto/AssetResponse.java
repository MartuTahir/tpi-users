package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/** A stored asset.
 *
 * @param hash lower-case SHA-256 hash
 * @param size stored byte count
 * @param contentType detected media type
 */
public record AssetResponse(String hash, long size, String contentType) { }
