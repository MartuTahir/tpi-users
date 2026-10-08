package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * A Google account was linked to an institutional account, on the
 * {@code users.events} topic. The Google token is never part of it.
 *
 * @param userId                  the account the Google account was linked to
 * @param googleSub               Google's stable id for the linked account
 * @param email                   the address Google reported, now the verified backup address
 * @param replacedSecondaryEmail  the backup address that was released, or {@code null} when none was
 */
// 4 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record GoogleAccountLinkedPayload(String userId, String googleSub, String email,
                                         String replacedSecondaryEmail) {
    /**
     * Validates the required fields.
     *
     * @param userId                  the account the Google account was linked to
     * @param googleSub               Google's stable id for the linked account
     * @param email                   the address Google reported
     * @param replacedSecondaryEmail  the released backup address, or {@code null}
     */
    public GoogleAccountLinkedPayload {
        Objects.requireNonNull(userId, "userId is required");
        Objects.requireNonNull(googleSub, "googleSub is required");
        Objects.requireNonNull(email, "email is required");
    }
}
