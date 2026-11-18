package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher.EventSource;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLifecycleService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationStatusPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationLifecycleServiceTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final OrganizationStatusPublisher statuses = mock(OrganizationStatusPublisher.class);
    private final KafkaTopicsProperties topics = new KafkaTopicsProperties(
            "users.events", "notifications.events", "identity.audit.events", "courses.events");
    private final ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker agentTokens =
            org.mockito.Mockito.mock(ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker.class);
    private final OrganizationLifecycleService service = new OrganizationLifecycleService(
            organizations, users, ephemeral, events, topics, statuses,
            org.mockito.Mockito.mock(ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard.class),
            agentTokens);

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void suspension_persists_state_and_invalidates_sessions_after_commit() {
        UUID organizationId = UUID.randomUUID();
        UUID firstUserId = UUID.randomUUID();
        UUID secondUserId = UUID.randomUUID();
        Organization organization = Organization.create("lifecycle-org", "Lifecycle Org");
        when(organizations.findByIdForUpdate(organizationId)).thenReturn(Optional.of(organization));
        when(users.findActiveIdsByOrganizationId(organizationId)).thenReturn(List.of(firstUserId, secondUserId));
        TransactionSynchronizationManager.initSynchronization();

        service.suspend(organizationId);

        assertThat(organization.getStatus()).isEqualTo(Organization.Status.SUSPENDED);
        verify(organizations).save(organization);
        verify(statuses).publishAfterCommit(organization);
        verifyOrganizationChangedEvent(organizationId);
        verify(ephemeral, never()).deleteSession(firstUserId);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(ephemeral).deleteSession(firstUserId);
        verify(ephemeral).deleteSession(secondUserId);
        verify(agentTokens).revokeAllForOrganization(organizationId,
                ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker.Reason.ORGANIZATION_SUSPENDED);
    }

    @Test
    void reactivation_publishes_the_active_state_and_organization_invalidation() {
        UUID organizationId = UUID.randomUUID();
        Organization organization = Organization.create("reactivate-org", "Reactivate Org");
        organization.suspend();
        when(organizations.findByIdForUpdate(organizationId)).thenReturn(Optional.of(organization));

        service.reactivate(organizationId);

        assertThat(organization.getStatus()).isEqualTo(Organization.Status.ACTIVE);
        verify(organizations).save(organization);
        verify(statuses).publishAfterCommit(organization);
        verifyOrganizationChangedEvent(organizationId);
        verify(ephemeral, never()).deleteSession(organizationId);
    }

    private void verifyOrganizationChangedEvent(UUID organizationId) {
        var payload = org.mockito.ArgumentCaptor.forClass(
                OrganizationLifecycleService.PermissionsChangedPayload.class);
        verify(events).publish(eq("users.events"), eq(organizationId.toString()), eq("PERMISSIONS_CHANGED"), eq(1),
                eq(new EventSource("organization", organizationId, organizationId)), payload.capture());
        assertThat(payload.getValue().scope()).isEqualTo("organization");
        assertThat(payload.getValue().organizationId()).isEqualTo(organizationId.toString());
    }
}
