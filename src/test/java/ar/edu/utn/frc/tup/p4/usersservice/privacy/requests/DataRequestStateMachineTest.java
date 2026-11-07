package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import org.junit.jupiter.api.Test;

import static ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestAction.*;
import static ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

class DataRequestStateMachineTest {

    @Test
    void theHappyPathWalksEveryState() {
        assertThat(DataRequestStateMachine.next(RECEIVED, VERIFY_IDENTITY)).contains(IDENTITY_VERIFIED);
        assertThat(DataRequestStateMachine.next(IDENTITY_VERIFIED, START_REVIEW)).contains(IN_REVIEW);
        assertThat(DataRequestStateMachine.decide(IN_REVIEW, DataRequestDecision.APPROVE)).contains(APPROVED);
        assertThat(DataRequestStateMachine.next(APPROVED, EXECUTE)).contains(IN_EXECUTION);
        assertThat(DataRequestStateMachine.next(IN_EXECUTION, CONFIRM_ALL)).contains(CONFIRMED_BY_ALL);
        assertThat(DataRequestStateMachine.next(CONFIRMED_BY_ALL, INFORM)).contains(INFORMED);
    }

    @Test
    void aPartialApprovalStaysApprovedAndARejectionCloses() {
        assertThat(DataRequestStateMachine.decide(IN_REVIEW, DataRequestDecision.APPROVE_PARTIAL)).contains(APPROVED);
        assertThat(DataRequestStateMachine.decide(IN_REVIEW, DataRequestDecision.REJECT)).contains(REJECTED);
        assertThat(DataRequestStateMachine.decide(RECEIVED, DataRequestDecision.APPROVE)).isEmpty();
    }

    @Test
    void anUnprovenIdentityRejectsFromReceivedOnly() {
        assertThat(DataRequestStateMachine.next(RECEIVED, REJECT_IDENTITY)).contains(REJECTED);
        assertThat(DataRequestStateMachine.next(IN_REVIEW, REJECT_IDENTITY)).isEmpty();
    }

    @Test
    void thePersonCanDesistUntilExecutionStarts() {
        for (DataRequestStatus from : new DataRequestStatus[] {RECEIVED, IDENTITY_VERIFIED, IN_REVIEW, APPROVED}) {
            assertThat(DataRequestStateMachine.next(from, DESIST)).contains(CANCELLED);
        }
        assertThat(DataRequestStateMachine.next(IN_EXECUTION, DESIST)).isEmpty();
        assertThat(DataRequestStateMachine.next(INFORMED, DESIST)).isEmpty();
    }

    @Test
    void onlyThePersonDesistsAndNobodyActsOnTheirOwnRequest() {
        assertThat(DataRequestStateMachine.actorMayPerform(DESIST, true)).isTrue();
        assertThat(DataRequestStateMachine.actorMayPerform(DESIST, false)).isFalse();
        assertThat(DataRequestStateMachine.actorMayPerform(DECIDE, true)).isFalse();
        assertThat(DataRequestStateMachine.actorMayPerform(EXECUTE, true)).isFalse();
        assertThat(DataRequestStateMachine.actorMayPerform(DECIDE, false)).isTrue();
    }

    @Test
    void terminalStatesHaveNoExit() {
        for (DataRequestStatus terminal : new DataRequestStatus[] {INFORMED, REJECTED, FAILED, CANCELLED}) {
            assertThat(terminal.isTerminal()).isTrue();
            for (DataRequestAction action : DataRequestAction.values()) {
                assertThat(DataRequestStateMachine.next(terminal, action)).isEmpty();
            }
        }
    }

    @Test
    void anHeirMayOnlyAskForAccess() {
        assertThat(RequesterType.HEIR.mayRequest(DataRequestType.ACCESS)).isTrue();
        assertThat(RequesterType.HEIR.mayRequest(DataRequestType.ERASURE)).isFalse();
        assertThat(RequesterType.ATTORNEY.mayRequest(DataRequestType.ERASURE)).isTrue();
    }
}
