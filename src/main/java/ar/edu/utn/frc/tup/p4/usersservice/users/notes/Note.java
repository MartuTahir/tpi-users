package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** A text note; it is never an account entity or a persisted history row.
 * @param id replacement-specific identifier
 * @param authorId trusted owner
 * @param text plain text
 * @param createdAt publication instant
 * @param expiresAt exclusive expiration instant
 */
@SuppressWarnings("PMD.CommentSize")
public record Note(UUID id, @JsonProperty("author_id") UUID authorId, String text,
                   @JsonProperty("created_at") Instant createdAt, @JsonProperty("expires_at") Instant expiresAt) {
}
