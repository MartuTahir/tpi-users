package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

/** Actions that move a request between states. */
public enum DataRequestAction {
    /** Re-authentication or admin verification succeeded. */
    VERIFY_IDENTITY,
    /** The identity could not be proven; the request is rejected with a reason. */
    REJECT_IDENTITY,
    /** The request enters review. */
    START_REVIEW,
    /** A resolver decides. */
    DECIDE,
    /** Strong confirmation to execute (erasure: after the quarantine). */
    EXECUTE,
    /** Every expected service answered. */
    CONFIRM_ALL,
    /** An error or a service that never answered. */
    FAIL,
    /** The answer reached the person, or the delivery was recorded. */
    INFORM,
    /** The person withdraws the request. Only the person can do this. */
    DESIST
}
