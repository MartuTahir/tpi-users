package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

/** Answer to "is this email on the roster behind this invitation code?". */
public enum RosterMembership {

    /** Courses answered 200: the email is on the cohort roster. */
    MEMBER,

    /** Courses answered 404: unknown code, or the email is not listed. */
    NOT_MEMBER,

    /** No answer: Courses down, slow, or the call was rejected (401/403/5xx). */
    UNAVAILABLE
}
