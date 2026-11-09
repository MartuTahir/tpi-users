package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher.EventSource;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLifecycleEventBackfillService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationAuditRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

class OrganizationLifecycleEventBackfillIT extends AbstractIntegrationTest {

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationLifecycleEventBackfillService backfill;

    @MockitoBean
    private AccountEventPublisher eventPublisher;

    @Test
    void rolls_back_the_marker_when_the_outbox_write_fails() {
        Organization organization = organizations.saveAndFlush(
                Organization.create("backfill-fail-" + UUID.randomUUID().toString().substring(0, 8),
                        "Backfill Failure"));
        doThrow(new IllegalStateException("outbox unavailable"))
                .when(eventPublisher).publish(anyString(), anyString(),
                        eq("ORGANIZATION_CREATED"), eq(1), any(EventSource.class),
                        any(OrganizationAuditRecorder.OrganizationCreatedPayload.class));

        assertThrows(IllegalStateException.class, () -> backfill.publishIfNeeded(organization.getId()));

        assertNull(organizations.findById(organization.getId()).orElseThrow().getLifecyclePublishedStatus());
    }
}
