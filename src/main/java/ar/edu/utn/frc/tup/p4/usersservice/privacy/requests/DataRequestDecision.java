package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

/** What a resolver decides; a partial approval keeps the request APPROVED. */
public enum DataRequestDecision {
    /** Approve the whole request. */
    APPROVE,
    /** Approve part of it; the rejected part carries its legal basis. */
    APPROVE_PARTIAL,
    /** Reject with the norm and the reason. */
    REJECT
}
