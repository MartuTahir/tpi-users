package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifying the email asks Courses, synchronously, whether the student is on
 * the roster behind their invitation code. On the roster: straight to ACTIVE,
 * and the onboarding gate takes over at first login. Otherwise: PENDING_COURSE,
 * waiting for STUDENT_ENROLLED. STUDENT_REGISTERED goes out either way,
 * because it is what makes Courses create the enrollment.
 */
@Import({TestActivationSpy.Config.class, TestRosterStub.Config.class})
class RosterActivationIT extends AbstractIntegrationTest {

    private static final String INVITATION_CODE = "K7M2P9QX4R";

    @Autowired RegistrationService registration;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @Autowired TestActivationSpy mailSpy;
    @Autowired TestRosterStub roster;

    private User registerAndVerify(RosterMembership answer) {
        String email = "roster-" + UUID.randomUUID() + "@utn.edu.ar";
        registration.registerStudent("Ana", "Perez", "1111", email,
                "validpassword1", INVITATION_CODE, "v1");
        roster.answer(answer);
        registration.activate(mailSpy.latestActivationToken());
        return repo.findByEmailAndDeletedAtIsNull(email).orElseThrow();
    }

    private boolean outboxHas(String eventType, User u) {
        return outbox.findAll().stream().anyMatch(e -> {
            try {
                var node = mapper.readTree(e.getPayload());
                return eventType.equals(node.path("eventType").asText())
                        && u.getId().equals(e.getAggregateId());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    @Test
    void a_student_on_the_roster_is_ACTIVE_right_after_verifying_the_email() {
        User u = registerAndVerify(RosterMembership.MEMBER);

        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void a_student_on_the_roster_still_has_onboarding_pending() {
        // ACTIVE is not "done": the onboarding gate (tour + GitHub) still holds
        // every route except its own until first login closes it.
        User u = registerAndVerify(RosterMembership.MEMBER);

        assertThat(u.isFirstLogin()).isTrue();
    }

    @Test
    void a_student_on_the_roster_gets_the_enabled_mail_not_the_pending_one() {
        User u = registerAndVerify(RosterMembership.MEMBER);

        assertThat(outboxHas(EmailType.WHITELISTING_RESOLVED.eventType(), u)).isTrue();
        assertThat(outboxHas(EmailType.REQUEST_PENDING.eventType(), u)).isFalse();
    }

    @Test
    void a_student_on_the_roster_still_publishes_STUDENT_REGISTERED() {
        User u = registerAndVerify(RosterMembership.MEMBER);

        assertThat(outboxHas("STUDENT_REGISTERED", u)).isTrue();
    }

    @Test
    void STUDENT_REGISTERED_carries_the_institutional_email() {
        // Courses matches the roster by email in roster-membership; the
        // enrollment consumer needs the same key or the two can disagree.
        User u = registerAndVerify(RosterMembership.NOT_MEMBER);

        assertThat(studentRegisteredPayload(u).path("institutionalEmail").asText())
                .isEqualTo(u.getEmail());
    }

    private com.fasterxml.jackson.databind.JsonNode studentRegisteredPayload(User u) {
        return outbox.findAll().stream()
                .filter(e -> "STUDENT_REGISTERED".equals(e.getEventType())
                        && u.getId().equals(e.getAggregateId()))
                .map(e -> {
                    try {
                        return mapper.readTree(e.getPayload()).path("payload");
                    } catch (Exception ex) {
                        throw new IllegalStateException(ex);
                    }
                })
                .findFirst()
                .orElseThrow();
    }

    @Test
    void a_student_NOT_on_the_roster_waits_in_PENDING_COURSE() {
        User u = registerAndVerify(RosterMembership.NOT_MEMBER);

        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(outboxHas(EmailType.REQUEST_PENDING.eventType(), u)).isTrue();
        assertThat(outboxHas("STUDENT_REGISTERED", u)).isTrue();
    }

    @Test
    void Courses_being_unavailable_does_not_fail_the_activation() {
        User u = registerAndVerify(RosterMembership.UNAVAILABLE);

        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(outboxHas("STUDENT_REGISTERED", u)).isTrue();
    }

    @Test
    void the_roster_is_asked_before_the_activation_transaction_opens() {
        registerAndVerify(RosterMembership.MEMBER);

        assertThat(roster.askedInsideTransaction()).isFalse();
    }

    @Test
    void the_roster_is_asked_with_the_registered_code_and_email() {
        User u = registerAndVerify(RosterMembership.MEMBER);

        assertThat(roster.lastInvitationCode()).isEqualTo(INVITATION_CODE);
        assertThat(roster.lastEmail()).isEqualTo(u.getEmail());
    }
}
