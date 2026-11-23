package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Stands in for Courses: answers the roster lookup with whatever the test sets,
 * and records what it was asked. The real HTTP adapter is covered by
 * CourseRosterClientTest.
 */
public class TestRosterStub extends CourseRosterClient {

    private volatile RosterMembership answer = RosterMembership.MEMBER;
    private volatile UUID responseOrganizationId;
    private volatile boolean omitOrganization;
    private volatile String lastInvitationCode;
    private volatile String lastEmail;
    private volatile UUID lastOrganizationId;
    private volatile boolean askedInsideTransaction;

    public TestRosterStub(ServiceTokenProvider serviceTokens, CourseClientProperties props) {
        super(serviceTokens, props);
    }

    public void answer(RosterMembership next) { this.answer = next; }

    /** Courses reports this organization instead of echoing the requested one. */
    public void responseOrganizationId(UUID next) { this.responseOrganizationId = next; }

    /** Courses answers a member without naming any organization: a contract error, so UNAVAILABLE. */
    public void omitResponseOrganization() { this.omitOrganization = true; }

    public void reset() {
        this.answer = RosterMembership.MEMBER;
        this.responseOrganizationId = null;
        this.omitOrganization = false;
        this.lastInvitationCode = null;
        this.lastEmail = null;
        this.lastOrganizationId = null;
        this.askedInsideTransaction = false;
    }

    public String lastInvitationCode() { return lastInvitationCode; }

    public String lastEmail() { return lastEmail; }

    public UUID lastOrganizationId() { return lastOrganizationId; }

    public boolean askedInsideTransaction() { return askedInsideTransaction; }

    @Override
    public CourseRosterCheck checkScoped(String invitationCode, String email, UUID organizationId) {
        this.lastInvitationCode = invitationCode;
        this.lastEmail = email;
        this.lastOrganizationId = organizationId;
        this.askedInsideTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        if (answer != RosterMembership.MEMBER) {
            return new CourseRosterCheck(answer, null, null);
        }
        if (omitOrganization) {
            return new CourseRosterCheck(RosterMembership.UNAVAILABLE, null, null);
        }
        return new CourseRosterCheck(answer, responseOrganizationId != null ? responseOrganizationId : organizationId, null);
    }

    @TestConfiguration
    public static class Config {
        @Bean @Primary
        TestRosterStub rosterStub(ServiceTokenProvider serviceTokens, CourseClientProperties props) {
            return new TestRosterStub(serviceTokens, props);
        }
    }
}
