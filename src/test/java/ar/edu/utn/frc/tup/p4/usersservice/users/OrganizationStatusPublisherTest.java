package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationStatusPublisher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrganizationStatusPublisherTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationStatusStore store = mock(OrganizationStatusStore.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final OrganizationStatusPublisher publisher = new OrganizationStatusPublisher(organizations, store, meters);

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void publishes_a_status_after_the_database_transaction_commits() {
        Organization organization = Organization.create("status-commit", "Status Commit");
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(organization);

        verifyNoInteractions(store);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(store).write(organization.getId(), "ACTIVE", organization.statusRevision());
    }

    @Test
    void does_not_publish_a_status_after_the_database_transaction_rolls_back() {
        Organization organization = Organization.create("status-rollback", "Status Rollback");
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(organization);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(store);
    }

    @Test
    void startup_replays_the_current_state_of_every_organization() throws Exception {
        Organization active = Organization.create("status-active", "Status Active");
        Organization suspended = Organization.create("status-suspended", "Status Suspended");
        suspended.suspend();
        when(organizations.findAll()).thenReturn(List.of(active, suspended));

        publisher.run(null);

        verify(store).write(active.getId(), "ACTIVE", active.statusRevision());
        verify(store).write(suspended.getId(), "SUSPENDED", suspended.statusRevision());
    }

    @Test
    void a_failed_post_commit_write_is_counted_and_does_not_fail_the_request() {
        Organization organization = Organization.create("status-failure", "Status Failure");
        doThrow(new IllegalStateException("redis down")).when(store).write(any(), anyString(), anyLong());
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(organization);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        assertThat(meters.counter("users.organization.status.write.failures").count()).isEqualTo(1.0);
    }

    @Test
    void startup_keeps_replaying_after_one_organization_fails() throws Exception {
        Organization first = Organization.create("status-first", "Status First");
        Organization second = Organization.create("status-second", "Status Second");
        when(organizations.findAll()).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("redis down")).when(store)
                .write(first.getId(), "ACTIVE", first.statusRevision());

        publisher.run(null);

        verify(store).write(second.getId(), "ACTIVE", second.statusRevision());
    }
}
