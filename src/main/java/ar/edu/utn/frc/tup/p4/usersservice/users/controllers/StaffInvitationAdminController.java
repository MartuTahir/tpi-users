package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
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

@RestController
@RequestMapping("${app.api.private-path}/staff-invitations")
public class StaffInvitationAdminController {
    private final WhitelistService whitelist;
    private final StaffInvitationTokenService tokens;

    public StaffInvitationAdminController(WhitelistService whitelist, StaffInvitationTokenService tokens) {
        this.whitelist = whitelist;
        this.tokens = tokens;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'GESTOR')")
    public void revoke(@AuthenticationPrincipal GatewayPrincipal actor, @PathVariable UUID id) {
        whitelist.revokeInvitation(actor.id(), id);
    }

    @PostMapping("/{id}/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ADMIN', 'GESTOR')")
    public StaffInvitationResponse resend(@AuthenticationPrincipal GatewayPrincipal actor, @PathVariable UUID id) {
        whitelist.resendInvitation(actor.id(), id);
        var invitation = tokens.findById(id).orElseThrow();
        return new StaffInvitationResponse(id.toString(), invitation.getState().name(), invitation.getExpiresAt());
    }
}
