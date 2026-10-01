package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Stands in for Courses: answers the roster lookup with whatever the test sets,
 * and records what it was asked. The real HTTP adapter is covered by
 * CourseRosterClientTest.
 */
public class TestRosterStub extends CourseRosterClient {

    private volatile RosterMembership answer = RosterMembership.UNAVAILABLE;
    private volatile String lastInvitationCode;
    private volatile String lastEmail;

    public TestRosterStub(ServiceTokenProvider serviceTokens, CourseClientProperties props) {
        super(serviceTokens, props);
    }

    public void answer(RosterMembership next) { this.answer = next; }

    public String lastInvitationCode() { return lastInvitationCode; }

    public String lastEmail() { return lastEmail; }

    @Override
    public RosterMembership check(String invitationCode, String email) {
        this.lastInvitationCode = invitationCode;
        this.lastEmail = email;
        return answer;
    }

    @TestConfiguration
    public static class Config {
        @Bean @Primary
        TestRosterStub rosterStub(ServiceTokenProvider serviceTokens, CourseClientProperties props) {
            return new TestRosterStub(serviceTokens, props);
        }
    }
}
