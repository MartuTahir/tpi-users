package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.io.InputStream;

/** Metadata and optional body of a stored public asset.
 *
 * @param hash lower-case SHA-256 hash
 * @param size stored byte count
 * @param contentType stored media type
 * @param body open stream, or {@code null} for metadata-only reads
 */
public record AssetObject(String hash, long size, String contentType, InputStream body) { }
