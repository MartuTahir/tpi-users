package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import java.time.Instant;
import java.util.UUID;

/**
 * A whitelist request that is due for expiration, with the position that orders
 * it among the others: expiration time first, identifier to break ties.
 *
 * @param id the request identifier
 * @param expiresAt when the request expires
 */
public record DueRequest(UUID id, Instant expiresAt) {
}
