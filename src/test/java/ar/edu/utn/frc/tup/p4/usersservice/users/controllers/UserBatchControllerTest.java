package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserBatchControllerTest {

    private final UserBatchService service = mock(UserBatchService.class);
    private final UserBatchController controller = new UserBatchController(service);
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static GatewayPrincipal principal(UUID organizationId) {
        return new GatewayPrincipal("service", null, "course-service", null, organizationId);
    }

    @Test
    void byEmails_without_organization_context_is_rejected_as_access_denied() {
        assertThatThrownBy(() -> controller.byEmails(principal(null), new ByEmailsRequest(List.of("a@utn.edu.ar"))))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ApiException.accessDenied().getType()));

        verifyNoInteractions(service);
    }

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
        when(service.byEmails(input, TUP_ID)).thenReturn(expected);

        Logger logger = (Logger) LoggerFactory.getLogger(UserBatchController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            List<UserBatchResponse> actual = controller.byEmails(principal(TUP_ID), new ByEmailsRequest(input));

            assertThat(actual).isEqualTo(expected);
            verify(service).byEmails(input, TUP_ID);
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
