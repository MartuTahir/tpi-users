package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.InvitationRedeemRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.InvitationRedeemService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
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
 * Public redeem of an invitation magic link. It lives in {@code auth/}
 * because it emits a session; the other invitation endpoints, which only
 * prepare the account, live in {@code users/}.
 */
@Tag(name = "Invitations (public)",
     description = "Redeem a course-invitation magic link and open a session.")
@RestController
@RequestMapping("${app.api.public-path}/invitations")
public class InvitationRedeemController {

    /** Redeem orchestration: roster check, activation and session. */
    private final InvitationRedeemService invitations;

    /** Reads the client IP and user agent of a request. */
    private final ClientContextResolver clientContext;
    /** Resolves the organization selected by the public slug. */
    private final CredentialService credentials;

    /** Hands the browser its device id on every login. */
    private final DeviceCookieService deviceCookies;

    /** Creates the public invitation redemption endpoint.
     *
     * @param invitationRedeemService redeem orchestration
     * @param clientContextResolver reads the client IP and user agent
     * @param credentialService resolves the public organization slug
     * @param deviceCookieService hands the browser its device id
     */
    public InvitationRedeemController(InvitationRedeemService invitationRedeemService,
                                      ClientContextResolver clientContextResolver,
                                      CredentialService credentialService,
                                      DeviceCookieService deviceCookieService) {
        this.invitations = invitationRedeemService;
        this.clientContext = clientContextResolver;
        this.credentials = credentialService;
        this.deviceCookies = deviceCookieService;
    }

    /**
 * Redeems the invitation: validates the code against the roster, activates
 * the account, issues the session cookies and reports {@code REDEEMED}.
 * @param req the token and the course code
 * @param request the HTTP request, read for the client IP and user agent
 * @param response the HTTP response that carries the session cookies
 * @return the session response (tokens travel in the cookies)
 */
    @Operation(summary = "Redeems an invitation link",
               description = """
                       Validates the code against the course roster, activates the account and
                       issues the `fu_at`/`fu_rt` cookies. Only `UNAVAILABLE` is retryable and
                       consumes nothing; a wrong code spends one of the five attempts, and the
                       fifth locks the link (`invitation-locked`).""")
    @ApiResponse(responseCode = "200", description = "Session issued. Tokens travel in the cookies.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-code` (wrong course code) or `validation`.")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation` (unknown, expired or used link).")
    @ApiResponse(responseCode = "409", description = "`type`: `invitation-locked` (wrong-code budget exhausted).")
    @ApiResponse(responseCode = "503", description = "`type`: `course-unavailable` (retryable; nothing consumed).")
    @PostMapping("/redeem")
    public SessionResponse redeem(@Valid @RequestBody InvitationRedeemRequest req,
                                  HttpServletRequest request, HttpServletResponse response) {
        ClientContext client = clientContext.resolve(request);
        var organization = credentials.requireActiveOrganization(req.organizationSlug());
        SessionResponse session = invitations.redeem(req.token(), req.invitationCode(), organization.id(), client,
                response);
        deviceCookies.write(response, client);
        return session;
    }
}
