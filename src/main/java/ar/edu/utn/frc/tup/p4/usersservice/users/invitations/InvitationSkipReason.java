package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/**
 * Why an entry of the roster was {@link InvitationKind#SKIPPED}. These are the
 * {@code reason} values Cursos receives in E2.
 */
public enum InvitationSkipReason {

    /** The account belongs to a role that is not a student. */
    NOT_A_STUDENT,

    /**
     * The account was deactivated (logically deleted). The row is never
     * physically removed (non-negotiable 6), so it is skipped, not invisible.
     */
    DEACTIVATED
}
