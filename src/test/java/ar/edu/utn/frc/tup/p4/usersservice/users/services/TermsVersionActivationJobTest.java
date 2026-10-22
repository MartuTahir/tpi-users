package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionEnforcementReachedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionPublishedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B3 - the activation job: promotion, retirement, and both domain events. */
class TermsVersionActivationJobTest {

    private static final Instant NOW = Instant.parse("2026-03-01T00:00:00Z");

    private final TermsVersionRepository versions = mock(TermsVersionRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final TermsAcceptanceRepository acceptances = mock(TermsAcceptanceRepository.class);
    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final KafkaTopicsProperties topics =
            new KafkaTopicsProperties("users.events", "notifications.events", "identity.audit.events", "courses.events");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private TermsVersionActivationJob job;

    @BeforeEach
    void setUp() {
        job = new TermsVersionActivationJob(
                versions, users, acceptances, new TermsVersionEventPublisher(events, topics),
                mock(TermsAuditRecorder.class),
                mock(PlatformTransactionManager.class), clock);
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull(any())).thenReturn(List.of());
    }

    @Test
    void promotesADueScheduledVersionAndRetiresThePreviousActiveOne() {
        TermsVersion active = TermsVersion.draft("v1");
        active.schedule(NOW.minusSeconds(10), NOW.minusSeconds(10), null);
        active.activate();
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW.minusSeconds(5), NOW.minusSeconds(1), null);
        when(versions.findByStatusInForUpdate(anyCollection()))
                .thenReturn(List.of(active, scheduled))   // promotion pass
                .thenReturn(List.of());                   // enforcement pass: no ACTIVE row requested back

        job.run();

        assertThat(active.getStatus()).isEqualTo(TermsVersionStatus.RETIRED);
        assertThat(active.getRetiredAt()).isEqualTo(NOW);
        assertThat(scheduled.getStatus()).isEqualTo(TermsVersionStatus.ACTIVE);
        verify(events).publish(eq("users.events"), eq(scheduled.getId().toString()), eq("TERMS_VERSION_PUBLISHED"),
                eq(1), eq(new AccountEventPublisher.EventSource("terms_version", scheduled.getId(), null)),
                eq(new TermsVersionPublishedPayload("v2", NOW.minusSeconds(1), null, false)));
    }

    @Test
    void publishesRequiresApprovalTrueWhenTheActivatedVersionHasAnEnforcementDate() {
        Instant enforcementDate = NOW.plusSeconds(60);
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW.minusSeconds(5), NOW.minusSeconds(1), enforcementDate);
        when(versions.findByStatusInForUpdate(anyCollection()))
                .thenReturn(List.of(scheduled))
                .thenReturn(List.of());

        job.run();

        verify(events).publish(eq("users.events"), eq(scheduled.getId().toString()), eq("TERMS_VERSION_PUBLISHED"),
                eq(1), eq(new AccountEventPublisher.EventSource("terms_version", scheduled.getId(), null)),
                eq(new TermsVersionPublishedPayload("v2", NOW.minusSeconds(1), enforcementDate, true)));
    }

    @Test
    void promotesPreAcceptedUsersWhenTheirVersionGoesActive() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW.minusSeconds(5), NOW.minusSeconds(1), null);
        when(versions.findByStatusInForUpdate(anyCollection()))
                .thenReturn(List.of(scheduled))
                .thenReturn(List.of());
        User preAccepted = User.create("First", "Last", "pre@utn.edu.ar", "hash", Role.STUDENT, "v1");
        preAccepted.preAcceptTerms("v2");
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull("v2")).thenReturn(List.of(preAccepted));

        job.run();

        assertThat(preAccepted.getAcceptedTermsVersion()).isEqualTo("v2");
        assertThat(preAccepted.getPreAcceptedTermsVersion()).isNull();
        verify(users).saveAll(List.of(preAccepted));
        verify(acceptances).saveAll(argThat((List<TermsAcceptance> saved) -> saved.size() == 1
                && saved.get(0).getUserId().equals(preAccepted.getId())
                && saved.get(0).getVersionCode().equals("v2")
                && saved.get(0).getEventType() == TermsAcceptanceEventType.ACCEPTED));
    }

    @Test
    void doesNothingWhenTheScheduledVersionIsNotDueYet() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(5)), null);
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of(scheduled));

        job.run();

        assertThat(scheduled.getStatus()).isEqualTo(TermsVersionStatus.SCHEDULED);
        verify(events, never()).publish(any(), any(), eq("TERMS_VERSION_PUBLISHED"), anyInt(), any(), any(), any());
    }

    @Test
    void publishesEnforcementReachedExactlyOnceWhenTheDateIsCrossed() {
        TermsVersion active = TermsVersion.draft("v1");
        Instant enforcementDate = NOW.minusSeconds(1);
        active.schedule(NOW.minusSeconds(10), NOW.minusSeconds(10), enforcementDate);
        active.activate();
        when(versions.findByStatusInForUpdate(anyCollection()))
                .thenReturn(List.of())        // promotion pass: nothing SCHEDULED
                .thenReturn(List.of(active));  // enforcement pass

        job.run();

        assertThat(active.getEnforcementNotifiedAt()).isEqualTo(NOW);
        verify(events).publish(eq("users.events"), eq(active.getId().toString()),
                eq("TERMS_VERSION_ENFORCEMENT_REACHED"), eq(1),
                eq(new AccountEventPublisher.EventSource("terms_version", active.getId(), null)),
                eq(new TermsVersionEnforcementReachedPayload("v1", enforcementDate)));
    }

    @Test
    void doesNotPublishEnforcementReachedTwice() {
        TermsVersion active = TermsVersion.draft("v1");
        active.schedule(NOW.minusSeconds(10), NOW.minusSeconds(10), NOW.minusSeconds(1));
        active.activate();
        active.markEnforcementNotified(NOW.minusSeconds(1));
        when(versions.findByStatusInForUpdate(anyCollection()))
                .thenReturn(List.of())
                .thenReturn(List.of(active));

        job.run();

        verify(events, never()).publish(
                any(), any(), eq("TERMS_VERSION_ENFORCEMENT_REACHED"), anyInt(), any(), any(), any());
    }
}
