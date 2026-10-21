package ar.edu.utn.frc.tup.p4.usersservice.users.enums;

/** Who is behind a row of the terms audit log. */
@SuppressWarnings("PMD.CommentSize")
public enum TermsAuditActorType {
    /** An administrator, acting on versions. */
    ADMIN,
    /** A person, acting on their own acceptance. */
    USER,
    /** The platform itself: the activation job. */
    SYSTEM
}
