package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationLifecycleEventBackfillRunnerTest {

    private static final UUID TUP_ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationLifecycleEventBackfillService backfill =
            mock(OrganizationLifecycleEventBackfillService.class);
    private final OrganizationLifecycleEventBackfillRunner runner =
            new OrganizationLifecycleEventBackfillRunner(organizations, backfill);

    @Test
    void includes_tup_and_continues_after_an_organization_failure() throws Exception {
        Organization tup = organization(TUP_ORGANIZATION_ID);
        Organization other = organization(UUID.randomUUID());
        when(organizations.findAll()).thenReturn(List.of(tup, other));
        doThrow(new IllegalStateException("outbox failure"))
                .when(backfill).publishIfNeeded(TUP_ORGANIZATION_ID);

        assertDoesNotThrow(() -> runner.run(null));

        verify(backfill).publishIfNeeded(TUP_ORGANIZATION_ID);
        verify(backfill).publishIfNeeded(other.getId());
    }

    private Organization organization(UUID id) {
        Organization organization = mock(Organization.class);
        when(organization.getId()).thenReturn(id);
        return organization;
    }
}
