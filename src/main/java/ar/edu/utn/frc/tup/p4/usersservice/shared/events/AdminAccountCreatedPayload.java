package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * Shared payload of the two ways an ADMIN account can come into existence
 * outside the normal RF-ROL-03 flow: the initial bootstrap
 * ({@code ADMIN-BOOTSTRAP-CREATED}) and the break-glass recovery
 * ({@code ADMIN-BREAKGLASS-RECOVERY}). Both only ever needed the same two
 * fields, so one record replaces what used to be two identical ones.
 *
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
