package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * A directory-relevant account was created or changed, on the {@code users.events}
 * topic. It carries the whole current state, so a consumer can overwrite its copy
 * without reading anything else.
 *
 * @param userId        the account id
 * @param firstNames    the account holder's first names
 * @param lastNames     the account holder's last names
 * @param role          the account role
 * @param accountStatus the account status
 */
// 5 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record UserUpsertedPayload(String userId, String firstNames, String lastNames, String role,
                                  String accountStatus) {
    /**
     * Validates that no field is null.
     *
     * @param userId        the account id
     * @param firstNames    the account holder's first names
     * @param lastNames     the account holder's last names
     * @param role          the account role
     * @param accountStatus the account status
     */
    public UserUpsertedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(firstNames, "firstNames is required");
        Objects.requireNonNull(lastNames, "lastNames is required");
        Objects.requireNonNull(role, "role is required");
        Objects.requireNonNull(accountStatus, "accountStatus is required");
    }
}
