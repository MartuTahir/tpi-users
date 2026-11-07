package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * The only place that knows which transitions a data request may make.
 *
 * <p>Pure and stateless: the caller applies the returned state and, in the
 * same transaction, writes the chain entry, the audit entry and the outbox
 * event. {@code overdue} is a flag, not a state: an expired deadline never
 * closes a request and never changes who resolves it.</p>
 */
public final class DataRequestStateMachine {

    /** Allowed transitions: from-state to action to next state. */
    private static final Map<DataRequestStatus, Map<DataRequestAction, DataRequestStatus>> TABLE =
            new EnumMap<>(DataRequestStatus.class);

    static {
        on(DataRequestStatus.RECEIVED, DataRequestAction.VERIFY_IDENTITY, DataRequestStatus.IDENTITY_VERIFIED);
        on(DataRequestStatus.RECEIVED, DataRequestAction.REJECT_IDENTITY, DataRequestStatus.REJECTED);
        on(DataRequestStatus.IDENTITY_VERIFIED, DataRequestAction.START_REVIEW, DataRequestStatus.IN_REVIEW);
        on(DataRequestStatus.IN_REVIEW, DataRequestAction.DECIDE, DataRequestStatus.APPROVED);
        on(DataRequestStatus.APPROVED, DataRequestAction.EXECUTE, DataRequestStatus.IN_EXECUTION);
        on(DataRequestStatus.IN_EXECUTION, DataRequestAction.CONFIRM_ALL, DataRequestStatus.CONFIRMED_BY_ALL);
        on(DataRequestStatus.IN_EXECUTION, DataRequestAction.FAIL, DataRequestStatus.FAILED);
        on(DataRequestStatus.CONFIRMED_BY_ALL, DataRequestAction.INFORM, DataRequestStatus.INFORMED);
        for (DataRequestStatus from : DataRequestStatus.cancellable()) {
            on(from, DataRequestAction.DESIST, DataRequestStatus.CANCELLED);
        }
    }

    private DataRequestStateMachine() {
    }

    private static void on(DataRequestStatus from, DataRequestAction action, DataRequestStatus to) {
        TABLE.computeIfAbsent(from, key -> new EnumMap<>(DataRequestAction.class)).put(action, to);
    }

    /**
     * @param from   the current state
     * @param action the action attempted
     * @return the next state, or empty when the transition is not allowed
     */
    public static Optional<DataRequestStatus> next(DataRequestStatus from, DataRequestAction action) {
        return Optional.ofNullable(TABLE.getOrDefault(from, Map.of()).get(action));
    }

    /**
     * REJECT is the one DECIDE outcome that does not land in APPROVED.
     *
     * @param from     the current state (must be IN_REVIEW to decide)
     * @param decision what the resolver decided
     * @return the next state, or empty when deciding is not allowed from {@code from}
     */
    public static Optional<DataRequestStatus> decide(DataRequestStatus from, DataRequestDecision decision) {
        if (from != DataRequestStatus.IN_REVIEW) {
            return Optional.empty();
        }
        return Optional.of(decision == DataRequestDecision.REJECT
                ? DataRequestStatus.REJECTED : DataRequestStatus.APPROVED);
    }

    /**
     * @param action     the action attempted
     * @param byTheOwner whether the actor is the person who filed the request
     * @return true only for DESIST by the owner, and for every other action
     *         by anyone but the owner: nobody acts on their own request
     */
    public static boolean actorMayPerform(DataRequestAction action, boolean byTheOwner) {
        return action == DataRequestAction.DESIST ? byTheOwner : !byTheOwner;
    }
}
