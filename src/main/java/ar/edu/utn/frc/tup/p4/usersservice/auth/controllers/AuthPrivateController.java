package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.PasswordChangeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes authenticated operations on the current person's session.
 */
@Tag(name = "Auth (session)",
     description = "Operations on the current session. They require a valid access token.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/auth")
public class AuthPrivateController {

    /** Coordinates session termination. */
    private final AuthService auth;
    /** Changes and validates account passwords. */
    private final PasswordService passwordService;
    /** Creates the response cookies used by the session endpoints. */
    private final SessionCookieService cookies;

    /**
     * Creates the controller with its authentication and cookie collaborators.
     *
     * @param authService session operations
     * @param passwords password operations
     * @param sessionCookies session cookie factory
     */
    public AuthPrivateController(AuthService authService, PasswordService passwords,
                                 SessionCookieService sessionCookies) {
        this.auth = authService;
        this.passwordService = passwords;
        this.cookies = sessionCookies;
    }

    // Exempt from ALL three gates: someone with a pending account, a forced
    // password change or pending onboarding still has to be able to log out.
    // The exit endpoint of a gate is exempt from both fine-grained gates.
    //
    // The refresh token to revoke travels in the fu_rt cookie, not in the
    // body: HttpOnly prevents the frontend from reading and sending it itself.
    /**
     * Closes a person's session and clears its session cookies.
     *
     * @param p authenticated gateway principal
     * @param refreshJti optional refresh-token identifier from the session cookie
     * @param response response receiving cookie-clearing headers
     */
    @Operation(summary = "Closes the session",
               description = """
                        Exempt from ALL THREE gates: someone with a pending account, a forced
                        password change, or incomplete onboarding must still be able to log out.
                        Blocking an account from both progressing and logging out creates a trap.

                        The body is OPTIONAL: without it, the session is closed; with the
                        `refreshToken`, that token family is also terminated.

                        The gateway caches session state for 3 seconds, so the old token may still
                        be accepted during that window. Wait about 4 seconds before concluding
                        that logout did not work.""")
    @ApiResponse(responseCode = "200", description = "Session closed.")
    @PostMapping("/logout")
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING})
    public void logout(@AuthenticationPrincipal GatewayPrincipal p,
                       @CookieValue(name = SessionCookieService.REFRESH_COOKIE, required = false) String refreshJti,
                       HttpServletResponse response) {
        requirePerson(p);
        auth.logout(p.id(), refreshJti);
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearAccess().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh().toString());
    }

    // Exempt from PASSWORD (it is that gate's way out) and from ONBOARDING too.
    // Without the second, RF-USR-01's initial ADMIN is locked out: it is born
    // with mustChangePassword=true AND firstLogin=true, so this route would be
    // cut by the onboarding gate while /me/onboarding would be cut by the
    // password one. See the exemption rule in task 8.
    /**
     * Changes the current password, closes the session, and clears its cookies.
     *
     * @param p authenticated gateway principal
     * @param req current and replacement passwords
     * @param response response receiving cookie-clearing headers
     */
    @Operation(summary = "Changes the current user's password",
               description = """
                        This is the EXIT from the password gate, so it is exempt from that gate and
                        the onboarding gate. Without the second exemption, the initial ADMIN would
                        be locked out: both conditions are pending at creation, so the onboarding
                        gate would block this route and the password gate would block
                        `/me/onboarding`.

                        **Changing the password CLOSES the session.** The user must sign in again;
                        the old tokens are no longer valid. The session cookies are cleared
                        in this same response, so the browser stops sending them.""")
    @ApiResponse(responseCode = "200", description = "Password changed. The session is closed.")
    @ApiResponse(responseCode = "401", description = """
            `type`: `invalid-credentials` if `currentPassword` does not match, or
            `not-authenticated` if the request carries no identity.""")
    @PostMapping("/password/change")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    public void changePassword(@AuthenticationPrincipal GatewayPrincipal p,
                               @Valid @RequestBody PasswordChangeRequest req,
                               HttpServletResponse response) {
        requirePerson(p);
        passwordService.change(p.id(), req.currentPassword(), req.newPassword());
        // Same as logout: the session is dead from this point on, so the
        // browser must drop the cookies. Otherwise the stale fu_at keeps
        // riding along on every request — including the NEXT login attempt on
        // a public route — and the gateway rejects it with session-closed
        // before it ever reaches the login logic. The user can only escape by
        // wiping cookies by hand.
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearAccess().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh().toString());
    }

    // These two routes operate on a PERSON'S session. A principal of type
    // "service" arrives with id() == null (GatewayIdentityFilter), and the
    // AccountGateInterceptor allows it through because the gates apply to
    // accounts. Without this check, a service token would still enter and
    // operate on the session:null key.
    //
    // 403, not 401: identity is not missing; it is the wrong kind. A 401 would
    // redirect to login (rule 3).
    /**
     * Requires an authenticated person principal.
     *
     * @param p gateway principal to validate
     */
    private void requirePerson(GatewayPrincipal p) {
        if (p == null || !p.isPerson() || p.id() == null) {
            throw ApiException.accessDenied();
        }
    }
}
