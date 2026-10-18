package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Defines StaffInvitationAdminController for staff invitations. */
@RestController
@RequestMapping("${app.api.private-path}/staff-invitations")
public class StaffInvitationAdminController {
    /** Stores the whitelist value. */
    private final WhitelistService whitelist;
    /** Stores the tokens value. */
    private final StaffInvitationTokenService tokens;
    /** Checks that a writer is an organization member, not a support actor. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * Creates the private invitation administration controller.
     * @param whitelistService whitelist administration use cases
     * @param invitationTokenService invitation token operations
     * @param resourceOrganizationGuard checks the actor's organization
     */
    public StaffInvitationAdminController(WhitelistService whitelistService,
                                          StaffInvitationTokenService invitationTokenService,
                                          OrganizationResourceGuard resourceOrganizationGuard) {
        this.whitelist = whitelistService;
        this.tokens = invitationTokenService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Performs the revoke operation.
     * This implementation preserves the contract for subclasses.
     * @param actor the actor value
     * @param id the id value
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@usersAuthorization.allowed(authentication, 'users.staff-invitations.write', 'ADMIN', 'GESTOR')")
    public void revoke(@AuthenticationPrincipal GatewayPrincipal actor, @PathVariable UUID id) {
        organizationGuard.requireWritableOrganizationActor(actor);
        whitelist.revokeInvitation(actor.id(), id);
    }

    /**
     * Performs the resend operation.
     * This implementation preserves the contract for subclasses.
     * @param actor the actor value
     * @param id the id value
     * @return the operation result
     */
    @PostMapping("/{id}/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("@usersAuthorization.allowed(authentication, 'users.staff-invitations.write', 'ADMIN', 'GESTOR')")
    public StaffInvitationResponse resend(@AuthenticationPrincipal GatewayPrincipal actor, @PathVariable UUID id) {
        organizationGuard.requireWritableOrganizationActor(actor);
        whitelist.resendInvitation(actor.id(), id);
        var invitation = tokens.findById(id).orElseThrow();
        return new StaffInvitationResponse(id.toString(), invitation.getState().name(), invitation.getExpiresAt());
    }
}
