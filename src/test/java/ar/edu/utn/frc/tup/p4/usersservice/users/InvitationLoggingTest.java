package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * AGENTS.md rule 7: the invitation flow never logs the token, the student's
 * e-mail, the link or the 6-digit code. A token in a log file is a stolen
 * token. This covers the listener, register, verify-otp and redeem.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvitationLoggingTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/users/public/invitations";
    private static final String PASSWORD = "Invitacion2026!";
    private static final String CODE = "PROG4-2026";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired CohortInvitationListener listener;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @Autowired TermsVersionRepository terms;
    @MockitoBean BackofficeParameterClient backoffice;

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }
    @MockitoBean CourseRosterClient roster;

    private ListAppender<ILoggingEvent> appender;
    private Logger root;

    @BeforeEach
    void attachAppender() {
        when(backoffice.fetchDomainParameter(any()))
                .thenReturn(Optional.of(new ParameterValue(List.of(), 1)));
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        root.detachAppender(appender);
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void assertNoSecretWasLogged(String... secrets) {
        assertThat(appender.list)
                .filteredOn(e -> {
                    String logged = fullLog(e);
                    for (String secret : secrets) {
                        if (logged.contains(secret)) {
                            return true;
                        }
                    }
                    return false;
                })
                .isEmpty();
    }

    /** Message plus stack trace: a logged exception hides secrets there too. */
    private static String fullLog(ILoggingEvent event) {
        String message = event.getFormattedMessage();
        if (event.getThrowableProxy() == null) {
            return message;
        }
        return message + System.lineSeparator() + ThrowableProxyUtil.asString(event.getThrowableProxy());
    }

    @Test
    void the_listener_logs_neither_the_token_nor_the_email_nor_the_link() {
        String email = uniqueEmail("log-listener");
        User u = User.createForOrganization(TUP_ID, "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        UUID cohort = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        String event = """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV","organization_id":"00000000-0000-4000-8000-000000000001",
                           "link_ttl_seconds":604800,"resend":false,
                           "entries":[{"roster_entry_id":"%s","email":"%s"}]}}
               """.formatted(UUID.randomUUID(), UUID.randomUUID(), cohort, entry, email);

        listener.consume(event);

        OutboxEvent mail = outbox.findAll().stream()
                .filter(e -> EmailType.COURSE_INVITATION_EXISTING.eventType().equals(e.getEventType()))
                .filter(e -> entry.equals(e.getAggregateId()))
                .findFirst()
                .orElseThrow();
        String link = link(mail);
        String token = link.substring(link.indexOf("token=") + "token=".length());

        assertNoSecretWasLogged(email, token, link, "enlace");
    }

    @Test
    void a_payload_that_cannot_be_read_logs_neither_the_value_nor_the_jackson_message() {
        // rosterEntryId carries an e-mail: Jackson's conversion error repeats
        // the rejected value in its message, and that value is exactly what
        // must never reach a log file (rule 7).
        String badValue = uniqueEmail("log-bad-entry");
        String event = """
               {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                "timestamp":"2026-10-06T12:00:00Z","producer":"tema-02-cursos-matricula",
                "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                           "link_ttl_seconds":604800,"resend":false,
                           "entries":[{"roster_entry_id":"%s","email":"otra@utn.edu.ar"}]}}
               """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), badValue);

        assertThatThrownBy(() -> listener.consume(event)).isInstanceOf(CourseEventPoisonException.class);

        assertNoSecretWasLogged(badValue);
        assertThat(appender.list)
                .anySatisfy(e -> {
                    assertThat(e.getFormattedMessage()).contains("KAFKA_EVENT_PAYLOAD_INVALID");
                    assertThat(e.getFormattedMessage()).contains("field=payload");
                    assertThat(e.getFormattedMessage()).contains("cause=InvalidFormatException");
                });
    }

    @Test
    void register_verify_and_redeem_log_no_token_email_link_or_code() throws Exception {
        String email = uniqueEmail("log-flow");
        UUID cohort = UUID.randomUUID();
        String token = tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();

        String registerBody = """
               {"token":"%s","first_names":"Ana","last_names":"Perez","legajo":"%s",
                "password":"%s","terms_version":"%s","organization_slug":"tup"}
               """.formatted(token, "L" + UUID.randomUUID().toString().substring(0, 10), PASSWORD,
                currentTermsVersion());
        assertThat(post(BASE + "/register", registerBody).statusCode()).isEqualTo(200);
        User created = repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email)).get(0);
        String code = otpCode(created.getId());
        assertThat(post(BASE + "/verify-otp",
                "{\"token\":\"" + token + "\",\"code\":\"" + code
                        + "\",\"organization_slug\":\"tup\"}").statusCode()).isEqualTo(200);
        when(roster.checkScoped(CODE, email, TUP_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, TUP_ID, cohort));
        assertThat(post(BASE + "/redeem",
                "{\"token\":\"" + token + "\",\"invitation_code\":\"" + CODE
                        + "\",\"organization_slug\":\"tup\"}")
                .statusCode()).isEqualTo(200);

        assertNoSecretWasLogged(email, token, code, CODE);
    }

    private String otpCode(UUID userId) {
        try {
            OutboxEvent mail = outbox.findAll().stream()
                    .filter(e -> EmailType.TWO_FACTOR_CODE.eventType().equals(e.getEventType()))
                    .filter(e -> userId.equals(e.getAggregateId()))
                    .findFirst()
                    .orElseThrow();
            return mapper.readTree(mail.getPayload()).get("payload")
                    .get("variables").get("code").asText();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String link(OutboxEvent mail) {
        try {
            return mapper.readTree(mail.getPayload()).path("payload").path("variables").path("enlace").asText();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
