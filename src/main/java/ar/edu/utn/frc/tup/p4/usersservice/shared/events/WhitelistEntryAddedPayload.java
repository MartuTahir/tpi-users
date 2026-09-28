package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The audit event of a whitelist entry being added, on the
 * {@code identity.audit.events} topic.
 *
 * @param entryId the id of the created whitelist entry
 * @param email   the whitelisted email
 * @param role    the role authorized for that email
 * @param addedBy the id of the operator who added it
 */
// 4 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record WhitelistEntryAddedPayload(String entryId, String email, String role, String addedBy) {
    /**
     * Validates that no field is null.
     *
     * @param entryId the id of the created whitelist entry
     * @param email   the whitelisted email
     * @param role    the role authorized for that email
     * @param addedBy the id of the operator who added it
     */
    public WhitelistEntryAddedPayload {
        Objects.requireNonNull(entryId, "entryId is required");
        Objects.requireNonNull(email, "email is required");
        Objects.requireNonNull(role, "role is required");
        Objects.requireNonNull(addedBy, "addedBy is required");
    }
}
