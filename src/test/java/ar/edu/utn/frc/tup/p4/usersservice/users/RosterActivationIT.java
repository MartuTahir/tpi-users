package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifying the email asks Courses, synchronously, whether the student is on
 * the roster behind their invitation code. On the roster: straight to ACTIVE,
 * and the onboarding gate takes over at first login. Otherwise: PENDING_COURSE,
 * waiting for STUDENT_ENROLLED. STUDENT_REGISTERED goes out either way,
 * because it is what makes Courses create the enrollment.
 */
@Import({TestActivationSpy.Config.class, TestRosterStub.Config.class, FakeBackoffice.Config.class})
class RosterActivationIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String INVITATION_CODE = "K7M2P9QX4R";

    @Autowired RegistrationService registration;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @Autowired TestActivationSpy mailSpy;
    @Autowired TestRosterStub roster;

    @BeforeEach
    void resetRosterStub() {
        roster.reset();
    }
    @Autowired StringRedisTemplate redis;
    @Autowired RegistrationProperties registrationProperties;
    @Autowired TermsVersionRepository terms;

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private User registerAndVerify(RosterMembership answer) {
        String email = "roster-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        roster.answer(RosterMembership.MEMBER);
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", INVITATION_CODE, currentTermsVersion(), TUP_ID);
        roster.answer(answer);
        registration.activate(mailSpy.latestActivationToken(), TUP_ID);
        return repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, email).orElseThrow();
    }

    private static String uniqueLegajo() {
        return "L" + UUID.randomUUID().toString().substring(0, 12);
    }

    private boolean outboxHas(String eventType, User u) {
        return outbox.findAll().stream().anyMatch(e -> {
            try {
                var node = mapper.readTree(e.getPayload());
                return eventType.equals(node.path("event_type").asText())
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

        assertThat(studentRegisteredPayload(u).path("institutional_email").asText())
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
        assertThat(roster.lastOrganizationId()).isEqualTo(TUP_ID);
    }

    private int mailCount(EmailType type, User u) {
        return (int) outbox.findAll().stream().filter(e -> {
            try {
                return type.eventType().equals(mapper.readTree(e.getPayload()).path("event_type").asText())
                        && u.getId().equals(e.getAggregateId());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        }).count();
    }

    private ListAppender<ILoggingEvent> captureServiceLog() {
        Logger logger = (Logger) LoggerFactory.getLogger(RegistrationService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private void releaseServiceLog(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(RegistrationService.class)).detachAppender(appender);
    }

    @Test
    void NOT_MEMBER_and_UNAVAILABLE_look_the_same_to_the_student() {
        User notMember = registerAndVerify(RosterMembership.NOT_MEMBER);
        User unavailable = registerAndVerify(RosterMembership.UNAVAILABLE);

        for (User u : new User[] {notMember, unavailable}) {
            assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
            assertThat(mailCount(EmailType.REQUEST_PENDING, u)).isEqualTo(1);
            assertThat(mailCount(EmailType.WHITELISTING_RESOLVED, u)).isZero();
            assertThat(outboxHas("STUDENT_REGISTERED", u)).isTrue();
        }
    }

    @Test
    void the_roster_cause_is_logged_without_the_invitation_code_or_the_email() {
        ListAppender<ILoggingEvent> appender = captureServiceLog();
        try {
            User notMember = registerAndVerify(RosterMembership.NOT_MEMBER);
            User unavailable = registerAndVerify(RosterMembership.UNAVAILABLE);

            var lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(lines).anyMatch(l -> l.contains(notMember.getId().toString())
                    && l.contains("cause=NOT_MEMBER"));
            assertThat(lines).anyMatch(l -> l.contains(unavailable.getId().toString())
                    && l.contains("cause=UNAVAILABLE"));
            assertThat(lines).noneMatch(l -> l.contains(INVITATION_CODE)
                    || l.contains(notMember.getEmail()) || l.contains(unavailable.getEmail()));
        } finally {
            releaseServiceLog(appender);
        }
    }

    @Test
    void a_student_on_the_roster_logs_no_waiting_cause() {
        ListAppender<ILoggingEvent> appender = captureServiceLog();
        try {
            registerAndVerify(RosterMembership.MEMBER);

            assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains("cause="));
        } finally {
            releaseServiceLog(appender);
        }
    }

    @Test
    void the_invitation_code_lives_for_the_configured_ttl() {
        String email = "ttl-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", INVITATION_CODE, currentTermsVersion(), TUP_ID);

        Long seconds = redis.getExpire("invitacion:00000000-0000-4000-8000-000000000001:" + email);

        assertThat(seconds).isNotNull().isPositive()
                .isLessThanOrEqualTo(registrationProperties.invitationTtl().toSeconds())
                .isGreaterThan(registrationProperties.invitationTtl().toSeconds() - 60);
    }

    @Test
    void resending_the_activation_link_renews_the_invitation_code_ttl() {
        String email = "renew-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", INVITATION_CODE, currentTermsVersion(), TUP_ID);
        redis.expire("invitacion:00000000-0000-4000-8000-000000000001:" + email, Duration.ofMinutes(5));
        assertThat(redis.getExpire("invitacion:00000000-0000-4000-8000-000000000001:" + email)).isLessThanOrEqualTo(300L);

        registration.resendActivation(email, TUP_ID);

        assertThat(redis.getExpire("invitacion:00000000-0000-4000-8000-000000000001:" + email))
                .isGreaterThan(registrationProperties.invitationTtl().toSeconds() - 60);
        assertThat(redis.opsForValue().get("invitacion:00000000-0000-4000-8000-000000000001:" + email)).isEqualTo(INVITATION_CODE);
    }

    @Test
    void a_new_registration_resets_a_stale_attempt_counter() {
        String email = "counter-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        // A previous (deleted/deactivated) account with the same email left a
        // stale counter within the TTL; the new sign-up must not inherit it.
        redis.opsForValue().set("invitacion-intentos:00000000-0000-4000-8000-000000000001:" + email, "7");

        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", INVITATION_CODE, currentTermsVersion(), TUP_ID);

        assertThat(redis.opsForValue().get("invitacion-intentos:00000000-0000-4000-8000-000000000001:" + email)).isNull();
    }
}
