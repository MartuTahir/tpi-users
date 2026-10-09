package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/**
 * How a roster e-mail was classified for a course-cohort invitation batch.
 * These are the {@code kind} values Cursos receives in E2
 * ({@code COHORT_INVITATIONS_CLASSIFIED}).
 */
public enum InvitationKind {

    /** No account exists for the e-mail: the student registers from scratch. */
    NEW,

    /** An ACTIVE STUDENT account exists: the link opens a session. */
    EXISTING,

    /**
     * A STUDENT account is mid-registration ({@code PENDING_EMAIL} or
     * {@code PENDING_COURSE}): the registration is resumed, not restarted.
     */
    RESUME,

    /** No link is sent for this entry; {@code reason} says why. */
    SKIPPED
}
