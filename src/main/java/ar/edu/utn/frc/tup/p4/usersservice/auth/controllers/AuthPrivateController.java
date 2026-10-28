package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.PasswordChangeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ActiveSessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceListResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceRenameRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionManagementService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Exposes authenticated operations on the current person's session.
 */
@Tag(name = "Auth (session)",
     description = "Operations on the current session. They require a valid access token.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/auth")
@SuppressWarnings("PMD.CommentSize")
public class AuthPrivateController {

    /** Status of a successful read. */
    private static final String HTTP_OK = "200";
    /** Status of a successful change with no body. */
    private static final String NO_CONTENT = "204";

    /** Coordinates session termination. */
    private final AuthService auth;
    /** Changes and validates account passwords. */
    private final PasswordService passwordService;
    /** Creates the response cookies used by the session endpoints. */
    private final SessionCookieService cookies;
    /** Lists and remotely closes active sessions. */
    private final SessionManagementService sessionManagement;
    /** DEC-56: the caller's trusted devices. */
    private final TrustedDeviceService trustedDevices;
    /** DEC-56: the per-user trusted-device cookie. */
    private final TrustedDeviceCookieService trustedCookies;

    /**
     * Creates the controller with its authentication and cookie collaborators.
     *
     * @param authService session operations
     * @param passwords password operations
     * @param sessionCookies session cookie factory
     * @param sessionService active-session operations
     * @param trustedDeviceService trusted-device operations
     * @param trustedDeviceCookies trusted-device cookie
     */
    public AuthPrivateController(AuthService authService, PasswordService passwords,
                                 SessionCookieService sessionCookies,
                                 SessionManagementService sessionService,
                                 TrustedDeviceService trustedDeviceService,
                                 TrustedDeviceCookieService trustedDeviceCookies) {
        this.auth = authService;
        this.passwordService = passwords;
        this.cookies = sessionCookies;
        this.sessionManagement = sessionService;
        this.trustedDevices = trustedDeviceService;
        this.trustedCookies = trustedDeviceCookies;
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
     * @param organizationRefreshJti optional refresh-token identifier of an organization session
     * @param platformRefreshJti optional refresh-token identifier of a platform session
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
    @ApiResponse(responseCode = HTTP_OK, description = "Session closed.")
    @ApiResponse(responseCode = "403", description =
            "The Gateway did not provide a current session identity.")
    @PostMapping("/logout")
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    public void logout(@AuthenticationPrincipal GatewayPrincipal p,
                       @CookieValue(name = SessionCookieService.REFRESH_COOKIE, required = false)
                       String organizationRefreshJti,
                       @CookieValue(name = SessionCookieService.PLATFORM_REFRESH_COOKIE, required = false)
                       String platformRefreshJti,
                       HttpServletResponse response) {
        requirePersonWithSession(p);
        // The access token says which namespace is closing: only that namespace's
        // cookies are read and cleared, so the other session in the same browser
        // keeps working.
        SessionCookieService.Namespace namespace = p.organizationId() == null
                ? SessionCookieService.Namespace.PLATFORM
                : SessionCookieService.Namespace.ORGANIZATION;
        String refreshJti = namespace == SessionCookieService.Namespace.PLATFORM
                ? platformRefreshJti : organizationRefreshJti;
        auth.logout(p.id(), p.sessionId(), refreshJti);
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearAccess(namespace).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh(namespace).toString());
    }

    // Exempt from PASSWORD (it is that gate's way out) and from ONBOARDING too.
    // Without the second, RF-USR-01's initial ADMIN is locked out: it is born
    // with mustChangePassword=true AND firstLogin=true, so this route would be
    // cut by the onboarding gate while /me/onboarding would be cut by the
    // password one. See the exemption rule in task 8.
    //
    // Also exempt from TERMS: the same ADMIN is born with acceptedTermsVersion
    // NULL too (DEC-T08), so without this a fresh install's first admin could
    // never change the one-time bootstrap password - this endpoint answered
    // 403 terms-pending before ever reaching PasswordService. /logout already
    // exempts all four gates for the same reason; this is the other exit a
    // gated account must always be able to reach.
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
    @ApiResponse(responseCode = HTTP_OK, description = "Password changed. The session is closed.")
    @ApiResponse(responseCode = "401", description = """
            `type`: `invalid-credentials` if `currentPassword` does not match, or
            `not-authenticated` if the request carries no identity.""")
    @PostMapping("/password/change")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING,
                      SkipAccountGate.Gate.TERMS})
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
        // The change closes every session of the person, so both namespaces are dropped.
        for (SessionCookieService.Namespace namespace : SessionCookieService.Namespace.values()) {
            response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearAccess(namespace).toString());
            response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh(namespace).toString());
        }
        // DEC-56: every trusted device of the user was revoked on the server (deleteSession);
        // drop the browser's own cookie too, best effort.
        trustedCookies.clear(response, p.id());
    }

    /**
     * Lists every active session owned by the authenticated person.
     * @param p authenticated gateway principal
     * @return active sessions owned by the caller
     */
    @Operation(summary = "Lists active sessions")
    @ApiResponse(responseCode = HTTP_OK, description = "Active sessions, newest activity first.")
    @GetMapping("/sessions")
    public List<ActiveSessionResponse> sessions(@AuthenticationPrincipal GatewayPrincipal p) {
        requirePersonWithSession(p);
        return sessionManagement.list(p.id(), p.sessionId());
    }

    /**
     * Remotely closes one session; retrying an already closed session is safe.
     * @param p authenticated gateway principal
     * @param sessionId session to close
     */
    @Operation(summary = "Closes another active session")
    @ApiResponse(responseCode = NO_CONTENT, description = "Session closed or already absent.")
    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeSession(@AuthenticationPrincipal GatewayPrincipal p,
                             @PathVariable String sessionId) {
        requirePersonWithSession(p);
        sessionManagement.close(p.id(), p.sessionId(), sessionId);
    }

    /**
     * Closes all of the person's sessions except the one making this request.
     * @param p authenticated gateway principal
     */
    @Operation(summary = "Closes all other active sessions")
    @ApiResponse(responseCode = NO_CONTENT, description = "Every other session is closed.")
    @DeleteMapping("/sessions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeOtherSessions(@AuthenticationPrincipal GatewayPrincipal p) {
        requirePersonWithSession(p);
        sessionManagement.closeOthers(p.id(), p.sessionId());
    }

    /**
     * Lists the caller's trusted devices.
     *
     * @param p authenticated gateway principal
     * @param request the request, to mark the current device
     * @param response unused; kept so the cookie transport has both halves
     * @return the devices, the limit and how many this call discarded
     */
    @Operation(summary = "Lists trusted devices",
            description = """
                    DEC-56. Before answering, devices beyond the current limit (the least recently
                    used ones) are discarded, and `trimmed` says how many. `current` marks the
                    browser making the request. `max_devices` 0 means the administrator turned the
                    feature off.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Trusted devices, most recently used first.")
    @GetMapping("/trusted-devices")
    public ResponseEntity<TrustedDeviceListResponse> listTrustedDevices(@AuthenticationPrincipal GatewayPrincipal p,
                                                                    HttpServletRequest request,
                                                                    HttpServletResponse response) {
        requirePerson(p);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(trustedDevices.list(p.id(), trustedCookies.transport(request, response)));
    }

    /**
     * Renames one trusted device of the caller.
     *
     * @param p authenticated gateway principal
     * @param id the device to rename
     * @param req the new label
     * @param request the request, to mark the current device
     * @param response unused; kept so the cookie transport has both halves
     * @return the updated device
     */
    @Operation(summary = "Renames a trusted device",
            description = """
                    DEC-56. The label is trimmed; `null`, empty or blank removes it. At most 40
                    characters and no control characters (`validation` otherwise). Renaming does not
                    change the device's lifetime, ranking or token, and is not audited. An id that is
                    malformed, unknown, expired or someone else's answers `trusted-device-not-found`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "The updated device, in the shape of a list item.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`.")
    @ApiResponse(responseCode = "404", description = "`type`: `trusted-device-not-found`.")
    @PatchMapping("/trusted-devices/{id}")
    public ResponseEntity<TrustedDeviceResponse> renameTrustedDevice(@AuthenticationPrincipal GatewayPrincipal p,
                                                                    @PathVariable String id,
                                                                    @RequestBody TrustedDeviceRenameRequest req,
                                                                    HttpServletRequest request,
                                                                    HttpServletResponse response) {
        requirePerson(p);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(trustedDevices.rename(p.id(), id, req.name(), trustedCookies.transport(request, response)));
    }

    /**
     * Revokes one trusted device of the caller.
     *
     * @param p authenticated gateway principal
     * @param id the device to revoke
     * @param request the request, to recognise the current device
     * @param response receives the cookie-clearing header when it is the current device
     */
    @Operation(summary = "Revokes one trusted device",
            description = """
                    DEC-56. An id that is malformed, unknown, expired or someone else's answers the
                    same `trusted-device-not-found`. Revoking the current device also deletes its
                    cookie.""")
    @ApiResponse(responseCode = NO_CONTENT, description = "Device revoked.")
    @ApiResponse(responseCode = "404", description = "`type`: `trusted-device-not-found`.")
    @DeleteMapping("/trusted-devices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeTrustedDevice(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable String id,
                                    HttpServletRequest request, HttpServletResponse response) {
        requirePerson(p);
        trustedDevices.revoke(p.id(), id, trustedCookies.transport(request, response));
    }

    /**
     * Revokes every trusted device of the caller, the current one included.
     *
     * @param p authenticated gateway principal
     * @param request the request
     * @param response receives the cookie-clearing header
     */
    @Operation(summary = "Revokes all trusted devices",
            description = "DEC-56. Idempotent: with no devices it also answers 204. The caller's own cookie is deleted.")
    @ApiResponse(responseCode = NO_CONTENT, description = "Every trusted device of the caller is revoked.")
    @DeleteMapping("/trusted-devices")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeAllTrustedDevices(@AuthenticationPrincipal GatewayPrincipal p, HttpServletRequest request,
                                        HttpServletResponse response) {
        requirePerson(p);
        trustedDevices.revokeAll(p.id(), trustedCookies.transport(request, response));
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

    private void requirePersonWithSession(GatewayPrincipal p) {
        requirePerson(p);
        if (p.sessionId() == null || p.sessionId().isBlank()) {
            throw ApiException.accessDenied();
        }
    }
}
