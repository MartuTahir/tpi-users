package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationResendOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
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
 * No slug means a platform invitation. {@code StaffInvitationSessionController} states the same rule
 * with its own resolver, so both are pinned by a test of their own.
 */
class StaffInvitationControllerScopeTest {

    private final StaffInvitationHandler handler = mock(StaffInvitationHandler.class);
    private final OrganizationEntryService organizations = mock(OrganizationEntryService.class);
    private final StaffInvitationController controller = new StaffInvitationController(handler, organizations);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void withoutASlugTheInvitationIsAPlatformOne(String slug) {
        controller.resend(new StaffInvitationResendOtpRequest("token", slug));

        verify(handler).resendOtp("token", null);
        verify(organizations, never()).requireActive(anyString());
    }

    @Test
    void aSlugScopesTheInvitationToThatOrganization() {
        UUID organizationId = UUID.randomUUID();
        Organization organization = mock(Organization.class);
        when(organization.getId()).thenReturn(organizationId);
        when(organizations.requireActive("tup")).thenReturn(organization);

        controller.resend(new StaffInvitationResendOtpRequest("token", "tup"));

        verify(handler).resendOtp("token", organizationId);
    }
}
