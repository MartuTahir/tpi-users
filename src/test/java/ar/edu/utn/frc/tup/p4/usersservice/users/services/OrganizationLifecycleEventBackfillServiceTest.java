package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OrganizationEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationLifecycleEventBackfillServiceTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationAuditRecorder audit = mock(OrganizationAuditRecorder.class);
    private final OrganizationLifecycleEventBackfillService backfill =
            new OrganizationLifecycleEventBackfillService(organizations, audit);

    @Test
    void publishes_created_for_an_active_organization_without_a_marker() {
        Organization organization = organization("backfill-active");
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));

        backfill.publishIfNeeded(organization.getId());

        verify(audit).publishCreated(organization, List.of());
        verify(organizations).findByIdForUpdate(organization.getId());
        org.junit.jupiter.api.Assertions.assertEquals(
                Organization.Status.ACTIVE, organization.getLifecyclePublishedStatus());
    }

    @Test
    void publishes_only_suspended_for_a_suspended_organization_without_a_marker() {
        Organization organization = organization("backfill-suspended");
        organization.suspend();
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));

        backfill.publishIfNeeded(organization.getId());

        verify(audit).publishStatus(organization.getId(), Organization.Status.SUSPENDED,
                OrganizationEventType.ORGANIZATION_SUSPENDED);
        org.junit.jupiter.api.Assertions.assertEquals(
                Organization.Status.SUSPENDED, organization.getLifecyclePublishedStatus());
    }

    @Test
    void does_not_publish_the_same_state_twice() {
        Organization organization = organization("backfill-idempotent");
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));

        backfill.publishIfNeeded(organization.getId());
        backfill.publishIfNeeded(organization.getId());

        verify(audit, times(1)).publishCreated(organization, List.of());
    }

    @Test
    void publishes_reactivated_when_a_published_suspension_returns_to_active() {
        Organization organization = organization("backfill-reactivated");
        organization.suspend();
        organization.markLifecyclePublishedStatus();
        organization.activate();
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));

        backfill.publishIfNeeded(organization.getId());

        verify(audit).publishStatus(organization.getId(), Organization.Status.ACTIVE,
                OrganizationEventType.ORGANIZATION_REACTIVATED);
    }

    private Organization organization(String slug) {
        return Organization.create(slug, "Lifecycle Backfill");
    }
}
