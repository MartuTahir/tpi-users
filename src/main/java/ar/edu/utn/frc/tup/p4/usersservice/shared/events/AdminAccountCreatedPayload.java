package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * Shared payload of the two ADMIN creations outside RF-ROL-03: bootstrap
 * ({@code ADMIN_BOOTSTRAP_CREATED}) and break-glass recovery
 * ({@code ADMIN_BREAKGLASS_RECOVERY}). Both need the same two fields.
 * @param userId the id of the created administrator account
 * @param email  the administrator email
 */
public record AdminAccountCreatedPayload(String userId, String email) {
    /**
     * Validates that no field is null.
     *
     * @param userId the id of the created administrator account
     * @param email  the administrator email
     */
    public AdminAccountCreatedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(email, "email is required");
    }
}
