package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ByEmailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserBatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.BatchEmailStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserBatchService;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserBatchControllerTest {

    private final UserBatchService service = mock(UserBatchService.class);
    private final UserBatchController controller = new UserBatchController(service);

    @Test
    void byEmails_delegates_to_service_and_logs_only_batch_size_never_emails() {
        String sensitiveEmail = "private.student@frc.utn.edu.ar";
        List<String> input = List.of(sensitiveEmail, "invited@frc.utn.edu.ar");
        List<UserBatchResponse> expected = List.of(
                new UserBatchResponse(
                        UUID.randomUUID().toString(),
                        sensitiveEmail,
                        "Ana",
                        "Perez",
                        "Ana Perez",
                        Role.STUDENT,
                        AccountStatus.ACTIVE,
                        Instant.parse("2026-10-05T20:15:30Z"),
                        BatchEmailStatus.REGISTERED),
                UserBatchResponse.nonRegistered("invited@frc.utn.edu.ar", BatchEmailStatus.INVITED));
        when(service.byEmails(input)).thenReturn(expected);

        Logger logger = (Logger) LoggerFactory.getLogger(UserBatchController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            List<UserBatchResponse> actual = controller.byEmails(new ByEmailsRequest(input));

            assertThat(actual).isEqualTo(expected);
            verify(service).byEmails(input);
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage())
                        .doesNotContain(sensitiveEmail)
                        .doesNotContain("invited@frc.utn.edu.ar");
            }
        } finally {
            logger.detachAppender(appender);
        }
    }
}
