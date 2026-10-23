package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.MailDeliveryResultPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The claim is the idempotency boundary of E5: a redelivered event id must not
 * touch the token, and a fresh one delegates with the parsed status.
 */
class InvitationDeliveryServiceTest {

    private static final UUID EVENT_ID = UUID.fromString("aaaa1111-bbbb-2222-cccc-333344445555");
    private static final UUID MAIL_EVENT_ID = UUID.fromString("bbbb1111-cccc-2222-dddd-333344445555");

    private ProcessedEventRepository processed;
    private InvitationTokenService tokens;
    private InvitationDeliveryService service;

    @BeforeEach
    void setUp() {
        processed = mock(ProcessedEventRepository.class);
        tokens = mock(InvitationTokenService.class);
        service = new InvitationDeliveryService(processed, tokens);
    }

    private MailDeliveryResultPayload payload(String status) {
        return new MailDeliveryResultPayload(MAIL_EVENT_ID, "roster-entry", "ana@utn.edu.ar",
                Instant.parse("2026-10-20T12:00:00Z"), status, null);
    }

    @Test
    void a_redelivered_event_id_is_a_no_op() {
        when(processed.claim(EVENT_ID.toString(), "MAIL_DELIVERY_RESULT")).thenReturn(false);

        service.handle(EVENT_ID, payload("SENT"));

        verifyNoInteractions(tokens);
    }

    @Test
    void a_fresh_event_id_applies_the_parsed_status() {
        when(processed.claim(EVENT_ID.toString(), "MAIL_DELIVERY_RESULT")).thenReturn(true);
        when(tokens.applyDelivery(any(), any(), any(), any(), anyString()))
                .thenReturn(InvitationDeliveryOutcome.APPLIED);

        service.handle(EVENT_ID, payload("BOUNCED"));

        verify(tokens).applyDelivery(eq(MAIL_EVENT_ID), eq(InvitationDeliveryStatus.BOUNCED),
                eq(Instant.parse("2026-10-20T12:00:00Z")), isNull(), eq("ana@utn.edu.ar"));
    }

    @Test
    void a_discarded_result_does_not_throw_so_the_claim_stays_committed() {
        when(processed.claim(EVENT_ID.toString(), "MAIL_DELIVERY_RESULT")).thenReturn(true);
        when(tokens.applyDelivery(any(), any(), any(), any(), anyString()))
                .thenReturn(InvitationDeliveryOutcome.UNKNOWN);

        service.handle(EVENT_ID, payload("SENT"));

        verify(tokens).applyDelivery(eq(MAIL_EVENT_ID), eq(InvitationDeliveryStatus.SENT),
                any(), isNull(), eq("ana@utn.edu.ar"));
    }
}
