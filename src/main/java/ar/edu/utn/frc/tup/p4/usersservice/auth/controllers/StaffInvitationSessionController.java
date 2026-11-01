package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.StaffInvitationSessionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public verification of a staff invitation mailbox code. It activates the
 * account and never opens a session: the invitee signs in next, with the
 * password and the second factor.
 */
@Tag(name = "Staff invitations (public)",
     description = "Verifies a staff invitation mailbox code and activates the account.")
@RestController
@RequestMapping("${app.api.public-path}/staff-invitations")
public class StaffInvitationSessionController {

    /** Activates the account after a successful mailbox code. */
    private final StaffInvitationSessionService sessions;

    /** Resolves public organization slugs through the users/auth boundary. */
    private final CredentialService credentials;

    /** Creates the public staff-invitation verification endpoint.
     *
     * @param invitationSessions activates the account after mailbox verification
     * @param credentialService resolves the public organization slug
     */
    public StaffInvitationSessionController(StaffInvitationSessionService invitationSessions,
                                            CredentialService credentialService) {
        this.sessions = invitationSessions;
        this.credentials = credentialService;
    }

    /**
 * Verifies the mailbox code and sends the invitee to sign in.
 *
 * @param request the invitation token and the mailbox code
 * @return the next step, always {@code sign_in}
 */
    @PostMapping("/verify-otp")
    @Operation(summary = "Verifies the invitation mailbox code and activates the account")
    @ApiResponse(responseCode = "200", description = """
            `next_step`: `sign_in`. The account is active and no session cookie is issued:
            the invitee signs in with the password and the second factor.""")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    @ApiResponse(responseCode = "409", description = """
            `type`: `invitation-no-longer-valid`. A platform invitation that can no longer be completed as
            issued (whoever invited lost the authority to give its pack, or the pack is gone). Nothing was
            created: ask the person who invited for a new invitation.""")
    public StaffInvitationStepResponse verify(@Valid @RequestBody StaffInvitationVerifyOtpRequest request) {
        // No slug means a platform invitation, which has no organization.
        String slug = request.organizationSlug();
        UUID organizationId = slug == null || slug.isBlank() ? null : credentials.requireActiveOrganization(slug).id();
        return sessions.verify(request.token(), request.code(), organizationId);
    }
}
