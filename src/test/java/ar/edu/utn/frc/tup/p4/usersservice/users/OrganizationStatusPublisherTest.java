package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationStatusPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrganizationStatusPublisherTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationStatusStore store = mock(OrganizationStatusStore.class);
    private final OrganizationStatusPublisher publisher = new OrganizationStatusPublisher(organizations, store);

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

        verify(store).write(organization.getId(), "ACTIVE");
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

        verify(store).write(active.getId(), "ACTIVE");
        verify(store).write(suspended.getId(), "SUSPENDED");
    }
}
