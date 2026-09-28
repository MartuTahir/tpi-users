package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The audit event of a manual admin account creation (RF-ROL-03), on the
 * {@code identity.audit.events} topic.
 *
 * @param userId    the id of the created account
 * @param email     the account email
 * @param role      the account role
 * @param createdBy the id of the operator who created it
 */
// 4 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record AccountCreatedByAdminPayload(String userId, String email, String role, String createdBy) {
    /**
     * Validates that no field is null.
     *
     * @param userId    the id of the created account
     * @param email     the account email
     * @param role      the account role
     * @param createdBy the id of the operator who created it
     */
    public AccountCreatedByAdminPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(email, "email is required");
        Objects.requireNonNull(role, "role is required");
        Objects.requireNonNull(createdBy, "createdBy is required");
    }
}
