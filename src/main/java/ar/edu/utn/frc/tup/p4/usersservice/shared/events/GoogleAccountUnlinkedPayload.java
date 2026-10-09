package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * A Google account stopped being linked to an institutional account, on the
 * {@code users.events} topic.
 *
 * @param userId    the account that lost the link
 * @param googleSub Google's stable id for the account that was unlinked
 * @param email     the address Google had reported for it
 */
public record GoogleAccountUnlinkedPayload(String userId, String googleSub, String email) {
    /**
     * Validates that no field is null.
     *
     * @param userId    the account that lost the link
     * @param googleSub Google's stable id for the account that was unlinked
     * @param email     the address Google had reported for it
     */
    public GoogleAccountUnlinkedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(googleSub, "googleSub is required");
        Objects.requireNonNull(email, "email is required");
    }
}
