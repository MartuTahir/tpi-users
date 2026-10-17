package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The order that matters: the audit event is written BEFORE Redis is touched,
 * so a failed outbox write leaves every link alive; and a blank e-mail revokes
 * the whole cohort instead of one pair.
 */
class InvitationRevocationServiceTest {

    private static final UUID COHORT = UUID.fromString("0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60");
    private static final UUID ACTOR = UUID.randomUUID();
    private static final String EMAIL = "ana@utn.edu.ar";

    private InvitationTokenService tokens;
    private AccountEventPublisher events;
    private InvitationRevocationService service;

    @BeforeEach
    void setUp() {
        tokens = mock(InvitationTokenService.class);
        events = mock(AccountEventPublisher.class);
        KafkaTopicsProperties topics = new KafkaTopicsProperties(
                "users.events", "notifications.events", "identity.audit.events", "courses.events");
        service = new InvitationRevocationService(tokens, events, topics,
                new CourseOriginProperties(UUID.fromString("00000000-0000-4000-8000-000000000001")));
    }

    @Test
    void the_audit_event_is_published_before_redis_is_touched() {
        service.revoke(COHORT, null, ACTOR);

        InOrder order = inOrder(events, tokens);
        order.verify(events).publish(eq("identity.audit.events"), eq(COHORT.toString()),
                eq("INVITATION_TOKEN_REVOKED"), eq(1),
                eq(new AccountEventPublisher.EventSource("course-cohort", COHORT,
                        UUID.fromString("00000000-0000-4000-8000-000000000001"))), any());
        order.verify(tokens).revokeCohort(COHORT);
    }

    @Test
    void an_email_revokes_only_that_pair() {
        service.revoke(COHORT, EMAIL, ACTOR);

        verify(tokens).revoke(COHORT, EMAIL);
        verify(tokens, never()).revokeCohort(any());
    }

    @Test
    void a_blank_email_revokes_the_whole_cohort() {
        service.revoke(COHORT, "   ", ACTOR);

        verify(tokens).revokeCohort(COHORT);
        verify(tokens, never()).revoke(any(), anyString());
    }
}
