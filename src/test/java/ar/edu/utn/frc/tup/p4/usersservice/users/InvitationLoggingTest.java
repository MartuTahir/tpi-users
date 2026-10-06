package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AGENTS.md rule 7: the invitation flow never logs the token, the student's
 * e-mail or the link. A token in a log file is a stolen token.
 */
class InvitationLoggingTest extends AbstractIntegrationTest {

    @Autowired CohortInvitationListener listener;
    @Autowired UserRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;

    private ListAppender<ILoggingEvent> appender;
    private Logger root;

    @BeforeEach
    void attachAppender() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        root.detachAppender(appender);
    }

    @Test
    void the_listener_logs_neither_the_token_nor_the_email_nor_the_link() {
        String email = "invit-log-" + UUID.randomUUID() + "@utn.edu.ar";
        User u = User.create("Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String event = """
               {"eventId":"%s","eventType":"COHORT_INVITATIONS_REQUESTED","eventVersion":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                "payload":{"batchId":"%s","courseCohortId":"%s","courseName":"Programacion IV",
                           "linkTtlSeconds":604800,"resend":false,
                           "entries":[{"rosterEntryId":"%s","email":"%s"}]}}
               """.formatted(UUID.randomUUID(), UUID.randomUUID(), cohort, entry, email);

        listener.consume(event);

        OutboxEvent mail = outbox.findAll().stream()
                .filter(e -> EmailType.COURSE_INVITATION_EXISTING.eventType().equals(e.getEventType()))
                .filter(e -> entry.equals(e.getAggregateId()))
                .findFirst()
                .orElseThrow();
        String link = link(mail);
        String token = link.substring(link.indexOf("token=") + "token=".length());

        assertThat(appender.list)
                .filteredOn(e -> e.getFormattedMessage().contains(email)
                        || e.getFormattedMessage().contains(token)
                        || e.getFormattedMessage().contains(link)
                        || e.getFormattedMessage().contains("enlace"))
                .isEmpty();
    }

    private String link(OutboxEvent mail) {
        try {
            return mapper.readTree(mail.getPayload()).path("payload").path("variables").path("enlace").asText();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
