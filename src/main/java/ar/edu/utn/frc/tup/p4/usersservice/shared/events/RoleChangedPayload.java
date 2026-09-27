package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The audit event of a role change, on the {@code identity.audit.events} topic.
 *
 * @param userId    the id of the account whose role changed
 * @param oldRole   the role before the change
 * @param newRole   the role after the change
 * @param changedBy the id of the operator who performed it
 */
// 4 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record RoleChangedPayload(String userId, String oldRole, String newRole, String changedBy) {
    /**
     * Validates that no field is null.
     *
     * @param userId    the id of the account whose role changed
     * @param oldRole   the role before the change
     * @param newRole   the role after the change
     * @param changedBy the id of the operator who performed it
     */
    public RoleChangedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(oldRole, "oldRole is required");
        Objects.requireNonNull(newRole, "newRole is required");
        Objects.requireNonNull(changedBy, "changedBy is required");
    }
}
