package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.OrganizationStatusReconciliationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OrganizationStatusReconciliationLock;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore.WriteResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationStatusReconciler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrganizationStatusReconcilerTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationStatusStore store = mock(OrganizationStatusStore.class);
    private final OrganizationStatusReconciliationLock lock = mock(OrganizationStatusReconciliationLock.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-29T12:00:00Z"), ZoneOffset.UTC);
    private final OrganizationStatusReconciler reconciler = new OrganizationStatusReconciler(organizations, store,
            lock, new OrganizationStatusReconciliationProperties(true, Duration.ofSeconds(30), 2,
                    Duration.ofMinutes(2)), meters, clock);

    private void stubPages(Organization... rows) {
        when(organizations.findAll(any(Pageable.class))).thenAnswer(call -> {
            Pageable page = call.getArgument(0);
            int from = (int) page.getOffset();
            int to = Math.min(rows.length, from + page.getPageSize());
            List<Organization> slice = from >= rows.length ? List.of() : List.of(rows).subList(from, to);
            return new PageImpl<>(slice, page, rows.length);
        });
    }

    @Test
    void restores_a_missing_key_and_counts_the_repair() {
        Organization active = Organization.create("recon-active", "Recon Active");
        Organization suspended = Organization.create("recon-suspended", "Recon Suspended");
        suspended.suspend();
        Organization third = Organization.create("recon-third", "Recon Third");
        stubPages(active, suspended, third);
        when(lock.acquire(anyString())).thenReturn(true);
        when(store.write(any(), anyString(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(WriteResult.WRITTEN, WriteResult.UNCHANGED, WriteResult.WRITTEN);

        reconciler.reconcile();

        verify(store).write(active.getId(), "ACTIVE", active.statusRevision());
        verify(store).write(suspended.getId(), "SUSPENDED", suspended.statusRevision());
        verify(store).write(third.getId(), "ACTIVE", third.statusRevision());
        assertThat(meters.counter("users.organization.status.repaired").count()).isEqualTo(2.0);
        assertThat(meters.get("users.organization.status.reconcile.last.success").gauge().value())
                .isEqualTo((double) clock.instant().getEpochSecond());
    }

    @Test
    void a_stale_revision_is_not_counted_as_a_repair() {
        Organization organization = Organization.create("recon-stale", "Recon Stale");
        stubPages(organization);
        when(lock.acquire(anyString())).thenReturn(true);
        when(store.write(any(), anyString(), org.mockito.ArgumentMatchers.anyLong())).thenReturn(WriteResult.STALE);

        reconciler.reconcile();

        assertThat(meters.counter("users.organization.status.repaired").count()).isZero();
    }

    @Test
    void a_failing_organization_does_not_stop_the_sweep_or_stamp_success() {
        Organization first = Organization.create("recon-first", "Recon First");
        Organization second = Organization.create("recon-second", "Recon Second");
        stubPages(first, second);
        when(lock.acquire(anyString())).thenReturn(true);
        when(store.write(first.getId(), "ACTIVE", first.statusRevision()))
                .thenThrow(new IllegalStateException("redis down"));
        when(store.write(second.getId(), "ACTIVE", second.statusRevision())).thenReturn(WriteResult.WRITTEN);

        reconciler.reconcile();

        verify(store).write(second.getId(), "ACTIVE", second.statusRevision());
        assertThat(meters.counter("users.organization.status.reconcile.failures").count()).isEqualTo(1.0);
        assertThat(meters.counter("users.organization.status.repaired").count()).isEqualTo(1.0);
        assertThat(meters.get("users.organization.status.reconcile.last.success").gauge().value()).isZero();
    }

    @Test
    void skips_the_sweep_when_another_instance_holds_the_lease() {
        when(lock.acquire(anyString())).thenReturn(false);

        reconciler.reconcile();

        verifyNoInteractions(organizations, store);
        verify(lock, never()).release(anyString());
    }

    @Test
    void an_unavailable_lock_or_database_never_throws_out_of_the_job() {
        when(lock.acquire(anyString())).thenThrow(new IllegalStateException("redis down"));
        reconciler.reconcile();

        doReturn(true).when(lock).acquire(anyString());
        when(organizations.findAll(any(Pageable.class))).thenThrow(new IllegalStateException("db down"));
        reconciler.reconcile();

        verify(lock).release(anyString());
    }
}
