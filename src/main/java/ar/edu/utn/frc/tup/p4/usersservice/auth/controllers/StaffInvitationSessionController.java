package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.StaffInvitationSessionService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public verification of a staff invitation mailbox code. It lives in
 * {@code auth/} because it emits a session; the other staff invitation
 * endpoints, which only prepare the account, live in {@code users/}.
 */
@Tag(name = "Staff invitations (public)",
     description = "Verifies a staff invitation mailbox code and opens a session.")
@RestController
@RequestMapping("${app.api.public-path}/staff-invitations")
public class StaffInvitationSessionController {

    /** The step that means a session was issued, so the login succeeded. */
    private static final String PORTAL_STEP = "portal";

    /** Opens the session after a successful mailbox code. */
    private final StaffInvitationSessionService sessions;

    /** Reads the client IP and user agent of a request. */
    private final ClientContextResolver clientContext;
    /** Resolves public organization slugs through the users/auth boundary. */
    private final CredentialService credentials;
    /** Hands the browser its device id after a new account signs in. */
    private final DeviceCookieService deviceCookies;

    /** Creates the public staff-invitation session endpoint.
     *
     * @param invitationSessions opens a session after mailbox verification
     * @param clientContextResolver reads the client IP and user agent
     * @param credentialService resolves the public organization slug
     * @param deviceCookieService hands the browser its device id
     */
    public StaffInvitationSessionController(StaffInvitationSessionService invitationSessions,
                                            ClientContextResolver clientContextResolver,
                                            CredentialService credentialService,
                                            DeviceCookieService deviceCookieService) {
        this.sessions = invitationSessions;
        this.clientContext = clientContextResolver;
        this.credentials = credentialService;
        this.deviceCookies = deviceCookieService;
    }

    /**
 * Verifies the mailbox code and opens a session when the account is new.
 *
 * @param request the invitation token and the mailbox code
 * @param httpRequest the HTTP request, read for the client IP and user agent
 * @param httpResponse the HTTP response that carries the session cookies
 * @return the next step, with {@code expires_in} when a session was issued
 */
    @PostMapping("/verify-otp")
    @Operation(summary = "Verifies the invitation mailbox code and opens a session")
    @ApiResponse(responseCode = "200", description = """
            `next_step`: `portal` and `expires_in` when the account was activated and the
            `fu_at`/`fu_rt` cookies were issued. `next_step`: `sign_in` when the account
            was already active; no session is issued.""")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    public StaffInvitationStepResponse verify(@Valid @RequestBody StaffInvitationVerifyOtpRequest request,
                                              HttpServletRequest httpRequest,
                                              HttpServletResponse httpResponse) {
        ClientContext client = clientContext.resolve(httpRequest);
        var organization = credentials.requireActiveOrganization(request.organizationSlug());
        StaffInvitationStepResponse step = sessions.verify(request.token(), request.code(), organization.id(), client,
                httpResponse);
        if (PORTAL_STEP.equals(step.nextStep())) {
            deviceCookies.write(httpResponse, client);
        }
        return step;
    }
}
