package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The same Google account reported another address at sign-in and the stored
 * address followed it, on the {@code users.events} topic.
 *
 * @param userId        the account the Google account is linked to
 * @param googleSub     Google's stable id for the linked account
 * @param previousEmail the address that was stored before
 * @param email         the address stored now
 */
@SuppressWarnings("PMD.CommentSize")
public record GoogleAccountEmailUpdatedPayload(String userId, String googleSub, String previousEmail,
                                               String email) {
    /**
     * Validates that no field is null.
     *
     * @param userId        the account the Google account is linked to
     * @param googleSub     Google's stable id for the linked account
     * @param previousEmail the address that was stored before
     * @param email         the address stored now
     */
    public GoogleAccountEmailUpdatedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(googleSub, "googleSub is required");
        Objects.requireNonNull(previousEmail, "previousEmail is required");
        Objects.requireNonNull(email, "email is required");
    }
}
