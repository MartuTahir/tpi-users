package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import java.util.EnumSet;
import java.util.Set;

/** Lifecycle states of a data request (see docs/privacy/HIERARCHY.md). */
public enum DataRequestStatus {
    /** Filed and waiting for identity verification. */
    RECEIVED,
    /** Identity proven by re-authentication or by the admin. */
    IDENTITY_VERIFIED,
    /** A resolver is reviewing it. */
    IN_REVIEW,
    /** Approved, total or partial; waiting for execution. */
    APPROVED,
    /** Running across the services. */
    IN_EXECUTION,
    /** Every expected service answered. */
    CONFIRMED_BY_ALL,
    /** The person was informed or the delivery was recorded. */
    INFORMED,
    /** Rejected with norm and reason (terminal). */
    REJECTED,
    /** Execution failed (terminal). */
    FAILED,
    /** The person desisted (terminal). */
    CANCELLED;

    /** @return true when no further transition is possible */
    public boolean isTerminal() {
        return this == INFORMED || this == REJECTED || this == FAILED || this == CANCELLED;
    }

    /** @return states a person can still withdraw (desist) from */
    public static Set<DataRequestStatus> cancellable() {
        return EnumSet.of(RECEIVED, IDENTITY_VERIFIED, IN_REVIEW, APPROVED);
    }
}
