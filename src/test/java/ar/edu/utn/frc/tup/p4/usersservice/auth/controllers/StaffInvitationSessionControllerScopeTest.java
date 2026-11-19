package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.StaffInvitationSessionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * No slug means a platform invitation. {@code StaffInvitationController} states the same rule with its
 * own resolver, so both are pinned by a test of their own.
 */
class StaffInvitationSessionControllerScopeTest {

    private final StaffInvitationSessionService sessions = mock(StaffInvitationSessionService.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final StaffInvitationSessionController controller =
            new StaffInvitationSessionController(sessions, credentials);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void withoutASlugTheCodeIsCheckedAsAPlatformInvitation(String slug) {
        controller.verify(new StaffInvitationVerifyOtpRequest("token", "123456", slug));

        verify(sessions).verify("token", "123456", null);
        verify(credentials, never()).requireActiveOrganization(anyString());
    }

    @Test
    void aSlugChecksTheCodeInsideThatOrganization() {
        UUID organizationId = UUID.randomUUID();
        when(credentials.requireActiveOrganization("tup"))
                .thenReturn(new CredentialService.OrganizationContext(organizationId, "tup"));

        controller.verify(new StaffInvitationVerifyOtpRequest("token", "123456", "tup"));

        verify(sessions).verify("token", "123456", organizationId);
    }
}
