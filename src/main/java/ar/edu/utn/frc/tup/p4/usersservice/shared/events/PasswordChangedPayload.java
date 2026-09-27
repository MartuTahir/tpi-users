package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code PASSWORD_CHANGED}. Carries no credential material:
 * consumers only learn that, when and how the password changed.
 *
 * @param userId    the account whose password changed
 * @param changedAt when the change was committed, ISO-8601
 * @param trigger   the flow that changed it, see {@link Trigger}
 */
public record PasswordChangedPayload(String userId, String changedAt, String trigger) {

    /** The flow that produced the change. */
    public enum Trigger {
        /** The authenticated user changed it, proving the current password. */
        USER_CHANGE,
        /** The user set it through a password-reset link. */
        PASSWORD_RESET
    }
}
