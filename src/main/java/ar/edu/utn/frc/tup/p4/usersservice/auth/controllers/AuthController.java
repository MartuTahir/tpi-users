package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.OrganizationAuthRequests;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondaryResetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * Public authentication endpoints: two-phase login, refresh, and password
 * recovery. All routes are anonymous — they sit under the public prefix
 * and the gateway forwards them without a JWT.
 */
@Tag(name = "Auth (public)",
     description = "Two-phase login, refresh, and password recovery. Anonymous: no token required.")
@RestController
@RequestMapping("${app.api.public-path}/auth")
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public class AuthController {

    /** HTTP 200 status code used in @ApiResponse annotations. */
    private static final String HTTP_OK = "200";
    /** Status of a request the service refuses to process. */
    private static final String BAD_REQUEST = "400";
    /** Status of an account whose state refuses the sign-in. */
    private static final String FORBIDDEN = "403";
    /** HTTP 429 status code used in @ApiResponse annotations. */
    private static final String TOO_MANY = "429";

    /** Largest refresh token accepted from the cookie. */
    private static final int MAX_REFRESH_TOKEN_LENGTH = 4096;
    /** The refresh cookie carries the persisted refresh-token identifier. */
    private static final Pattern JTI_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** Phase 1/2 auth and session orchestration. */
    private final AuthService auth;
    /** Password reset flow (link generation, confirmation). */
    private final PasswordService passwordService;
    /** Builds the session cookies issued on login/refresh. */
    private final SessionCookieService cookies;
    /** Reads the client IP and user agent of a request. */
    private final ClientContextResolver clientContext;
    /** Resolves the organization selected by the public URL. */
    private final CredentialService credentials;
    /** Hands the browser its device id on every login. */
    private final DeviceCookieService deviceCookies;
    /** DEC-56: reads and writes the per-user trusted-device cookie. */
    private final TrustedDeviceCookieService trustedCookies;

    /** Builds the public authentication controller.
     * @param incomingAuth the auth service driving login, verify, and refresh
     * @param incomingPasswordService password reset flow
     * @param incomingCookies session cookie builder
     * @param incomingClientContext client IP and user-agent resolver
     * @param credentialService resolver for organization scopes
     * @param incomingDeviceCookies hands the browser its device id
     * @param incomingTrustedCookies reads and writes trusted-device cookies
     */
    public AuthController(AuthService incomingAuth, PasswordService incomingPasswordService,
                          SessionCookieService incomingCookies, ClientContextResolver incomingClientContext,
                          CredentialService credentialService, DeviceCookieService incomingDeviceCookies,
                          TrustedDeviceCookieService incomingTrustedCookies) {
        this.auth = incomingAuth;
        this.passwordService = incomingPasswordService;
        this.cookies = incomingCookies;
        this.clientContext = incomingClientContext;
        this.credentials = credentialService;
        this.deviceCookies = incomingDeviceCookies;
        this.trustedCookies = incomingTrustedCookies;
    }

    /**
     * Login phase 1 validates credentials and either starts 2FA or returns a trusted-device session.
     * @param req credentials, organization slug, and optional force_challenge
     * @param request request metadata and trusted-device cookie
     * @param response session and trusted-device cookies
     * @return the 2FA challenge or session metadata
     */
    @Operation(summary = "Login phase 1: validates credentials and triggers 2FA",
                description = """
 **Does NOT return tokens.** Returns a `challengeId`; tokens are issued only
                        by `/2fa/verify`. `second_factor` says how the second step is answered:

                        - `EMAIL`: a six-digit code was sent by email. `masked_email` and `channel`
                          say where.
                        - `TOTP`: the user has an authenticator app, so nothing is sent and
                          `masked_email` and `channel` are `null`. The code is the six digits the app
                          shows, or a recovery code.

                        The stack has no mail server: an email code is queued in `outbox_events` and
                        can be read from the development inbox (`/dev/`).

                        **Trusted device (DEC-56).** The password is always checked first. If the
                        browser then presents the `fu_td_<id>` cookie of THAT user and it is valid, the
                        second factor is skipped: the answer is a session (`expires_in`,
                        `trusted_device: true`, tokens as cookies) instead of a challenge. Send
                        `force_challenge: true` to ignore the cookie (admin removal, emergency code).
                        `remember_device_allowed` in the challenge says whether the verification
                        screen may offer to remember the device.""")
    @ApiResponse(responseCode = HTTP_OK, description = """
             Credentials accepted. With `second_factor` `EMAIL` the code is sent by email; with `TOTP`
             nothing is sent.""")
    @ApiResponse(responseCode = "401", description = "`type`: `invalid-credentials`.")
    @ApiResponse(responseCode = FORBIDDEN, description = """
             Only after the password checked out: `pending-account` (e-mail not activated yet) or
             `account-suspended` (suspended by a platform operator). No code is sent.""")
    @ApiResponse(responseCode = TOO_MANY, description = """
             `type`: `too-many-attempts`. Two distinct, separate budgets apply: login failures
             per email and ISSUED 2FA challenges per email. The second prevents a stolen
             password from being used to flood the account owner's inbox.""")
    @PostMapping("/login")
    public Object login(@Valid @RequestBody OrganizationAuthRequests.Login req, HttpServletRequest request,
                        HttpServletResponse response) {
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        ClientContext client = clientContext.resolve(request);
        LoginResult result = auth.login(req.email(), req.password(), organization.id(), req.forced(),
                trustedCookies.transport(request, response), client);
        return switch (result) {
            case LoginResult.Challenge challenge -> challenge.response();
            case LoginResult.Session session -> {
                cookies.writeTo(response, session.tokens());
                deviceCookies.write(response, client);
                yield SessionResponse.from(session.tokens(), true);
            }
        };
    }

    /**
 * Sends another login code to the institutional mailbox or the verified backup.
 *
 * @param req the open challenge and the mailbox
 * @return where the new code was sent
 */
    @Operation(summary = "Sends the login code to another mailbox of the same challenge",
            description = """
                    Does not open a new challenge. `SECONDARY` without a verified backup
                    answers `secondary-not-verified` and does not spend the `2fa` quota.
                    An unknown challenge answers `invalid-code`. So does a challenge of a user
                    with an authenticator app (`second_factor` `TOTP`): no code is mailed to them,
                    so there is nothing to send elsewhere. So does `SECONDARY` on a challenge opened by a
                    Google sign-in when the backup address is the Google address: the Gmail that signed in
                    cannot also receive the second factor, and the challenge says `alternate_available:
                    false`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "The new code was sent to the requested mailbox.")
    @ApiResponse(responseCode = BAD_REQUEST, description = """
             `type`: `invalid-code`, for an unknown or expired challenge, for one that is answered
             with an authenticator app and for `SECONDARY` on a Google challenge whose backup address is
             the Google address.""")
    @ApiResponse(responseCode = FORBIDDEN, description = """
             `type`: `account-suspended`, for a challenge whose account was suspended after the
             password step. No code is sent.""")
    @ApiResponse(responseCode = "409", description = "`type`: `secondary-not-verified`.")
    @ApiResponse(responseCode = TOO_MANY, description = "`type`: `too-many-attempts`.")
    @PostMapping("/2fa/alternate")
    public AlternateCodeResponse alternate(@Valid @RequestBody OrganizationAuthRequests.AlternateCode req) {
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        return auth.sendAlternateCode(req.challengeId(), req.channel(), organization.id());
    }

    /**
 * Login phase 2: verifies the code and issues tokens.
 *
 * <p>Safe to extend: callers overriding this should preserve the response
 * shape (tokens set as cookies + body) and the anti-enumeration policy
 * (the same response for unknown, expired, and incorrect codes).
 *
 * @param req      the 2FA body (challengeId + code).
 * @param request  the HTTP request, read for the client IP and user agent.
 * @param response the HTTP response used to set the new session cookies.
 * @return the {@link SessionResponse} built from the issued tokens.
 */
    @Operation(summary = "Login phase 2: verifies the code and issues tokens",
               description = """
                       The only endpoint that issues a person's access and refresh token pair.

                       `code` depends on `second_factor` of the login: six digits (the emailed code, or
                       the one the authenticator app shows), or, for a user with an app only, a recovery
                       code as `XXXXX-XXXXX`. The hyphen is optional and spaces, case and a trailing
                       line break are ignored. A recovery code works once. The email code does not
                       accept an ordinary recovery code. An eligible existing ACTIVE administrator can
                       instead use an operator-issued `EM-XXXXX-XXXXX-XXXXX-XXXXX` emergency code with
                       the same password challenge. It expires 15 minutes after issuance, works once,
                       and is accepted only here; it does not disable the authenticator app.

                       **Remember this device (DEC-56).** With `remember_device: true`, and when the limit is
                       above 0 and no forced password change is pending, the browser becomes a trusted device (`fu_td_<id>` cookie) and the
                       answer carries `trusted_device: true`. It is best-effort and never fails the
                       login: if it could not be done, an emergency code was used, or the account must
                       change its password first, the answer is
                       `trusted_device: false`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Tokens issued.")
    @ApiResponse(responseCode = BAD_REQUEST, description = """
             `type`: `invalid-code` (or `validation` if the body does not match the schema).
             The same error is returned for an incorrect code, an expired code, a used recovery
             code and an unknown email; different errors would create an enumeration oracle
             (non-negotiable 5). An expired challenge also produces this response. An emergency
             code has its own 15-minute lifetime and still requires a live password challenge.""")
    @ApiResponse(responseCode = FORBIDDEN, description = """
             `type`: `account-suspended`, when the account was suspended after the password step
             (emergency codes included). No session is issued and no access is recorded.""")
    @ApiResponse(responseCode = TOO_MANY, description = """
             `type`: `too-many-attempts`. For an email code the attempts of the challenge are
             counted. With an authenticator app the failures are counted per user, in a counter
             shared with the other checks that take a code without a session; the answer carries
             `retry_after_seconds`. The signed-in `/me/totp` operations have a counter of their
             own.""")
    @PostMapping("/2fa/verify")
    public SessionResponse verify(@Valid @RequestBody OrganizationAuthRequests.VerifyTwoFactor req, HttpServletRequest request,
                                  HttpServletResponse response) {
        ClientContext client = clientContext.resolve(request);
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        VerifyResult verified = auth.verifyTwoFactor(req.challengeId(), req.code(), organization.id(), client,
                req.rememberDevice(), trustedCookies.transport(request, response));
        cookies.writeTo(response, verified.tokens());
        deviceCookies.write(response, client);
        return SessionResponse.from(verified.tokens(), verified.trustedDevice());
    }

    /**
 * Signs in with a Google account that is already linked. The second factor is asked unless
 * the browser is a trusted device of the account.
 *
 * @param req the Google ID token.
 * @param request the HTTP request, for the client address and user agent.
 * @param response the HTTP response used to set the session cookies.
 * @return the second-factor challenge, or the session metadata; the tokens travel in cookies.
 */
    @Operation(summary = "Signs in with a linked Google account",
            description = """
                    Finds the account by Google's account id, never by email. It does not create an
                    account and does not link one: an unlinked Google answers `google-not-linked`
                    and says nothing about whose address it is. Google replaces the password, not the
                    second factor: it is asked like after a correct `/login`.

                    **Second factor.** The answer is the one of `/login`. By default it is a challenge
                    (`challenge_id`, `second_factor` `EMAIL` or `TOTP`, ...) that is completed with
                    `/2fa/verify`; the session, the cookies and the access history are those of that call.
                    If the browser presents the `fu_td_<id>` cookie of THAT account (trusted device,
                    DEC-56) the second factor is skipped and the answer is a session (`expires_in`,
                    `trusted_device: true`, tokens as cookies).

                    If Google reports another address for the same account, the stored address
                    follows it. If that address cannot be used, the answer is `google-email-unusable`,
                    there is no session and the link is kept.""")
    @ApiResponse(responseCode = HTTP_OK, description = """
             The second-factor challenge, or the session when a trusted device skipped it (the tokens
             are then set as cookies).""")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `invalid-google-credential`.")
    @ApiResponse(responseCode = "401", description = "`type`: `google-not-linked`.")
    @ApiResponse(responseCode = FORBIDDEN, description = """
             `type`: `pending-account` (e-mail not activated yet) or `account-suspended` (suspended by
             a platform operator). No session is issued.""")
    @ApiResponse(responseCode = "409", description = "`type`: `google-email-unusable`.")
    @ApiResponse(responseCode = TOO_MANY, description = "`type`: `too-many-attempts`, counted per Google account.")
    @ApiResponse(responseCode = "503", description = "`type`: `google-unavailable`. No client id is configured.")
    @PostMapping("/google")
    public Object google(@Valid @RequestBody OrganizationAuthRequests.GoogleLogin req, HttpServletRequest request,
                         HttpServletResponse response) {
        ClientContext client = clientContext.resolve(request);
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        LoginResult result = auth.loginWithGoogle(req.credential(), client, organization.id(),
                trustedCookies.transport(request, response));
        return switch (result) {
            case LoginResult.Challenge challenge -> challenge.response();
            case LoginResult.Session session -> {
                cookies.writeTo(response, session.tokens());
                deviceCookies.write(response, client);
                yield SessionResponse.from(session.tokens(), true);
            }
        };
    }

    /**
 * PUBLIC route: the refresh token travels in the fu_rt cookie, never in the body.
 * Without the cookie, there is no way to distinguish "there was never a session"
 * from "the session was closed"; both use the same type as an invalid jti.
 *
 * @param refreshJti the refresh token id read from the {@code fu_rt} cookie.
 * @param request the active organization selected by the public route.
 * @param response   the HTTP response used to set the new session cookies.
 * @return a new {@link SessionResponse} built from the rotated tokens.
 */
    @Operation(summary = "Rotates the refresh token and issues a new access token",
                description = """
                        It is deliberately PUBLIC: the refresh token travels in the `fu_rt`
                        cookie, not in the body or `Authorization`. The expired access token
                        cannot authenticate the request.

                        The refresh token is ROTATED on every use. Reusing an old one is treated
                        as a theft signal and revokes the entire token family.""")
    @ApiResponse(responseCode = HTTP_OK, description = "New pair issued. The previous refresh token is invalidated.")
    @ApiResponse(responseCode = "401", description = """
             `type`: `session-closed` when the session no longer exists because of logout,
             password change, remote closure, detected reuse, or a missing cookie. Never
             `invalid-credentials`: no password is entered in this flow. Suspending an account
             deletes its sessions, so a suspended account normally gets this answer too.""")
    @ApiResponse(responseCode = FORBIDDEN, description = """
             `type`: `pending-account` or `account-suspended`, only when the session is still alive,
             e.g. a refresh racing the suspension. The refresh token is not consumed.""")
    @PostMapping("/refresh")
    public SessionResponse refresh(
            @Valid @RequestBody OrganizationAuthRequests.Refresh request,
            @CookieValue(name = SessionCookieService.REFRESH_COOKIE, required = false) String refreshJti,
            HttpServletResponse response) {
        if (refreshJti == null || refreshJti.isBlank()) {
            throw ApiException.sessionClosed();
        }
        if (refreshJti.length() > MAX_REFRESH_TOKEN_LENGTH) {
            throw ApiException.sessionClosed();
        }
        if (!JTI_PATTERN.matcher(refreshJti).matches()) {
            throw ApiException.invalidFormat("refreshToken must be a UUID");
        }
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(
                request.organizationSlug());
        TokenResponse tokens = auth.refresh(refreshJti, organization.id());
        cookies.writeTo(response, tokens);
        return SessionResponse.from(tokens);
    }

    /**
 * Requests a password reset link.
 *
 * <p>Safe to extend: callers overriding this must keep the constant
 * response (anti-enumeration, non-negotiable 5).
 *
 * @param req the reset request body (e-mail).
 * @return a constant message map, identical whether or not the account exists.
 */
    @Operation(summary = "Requests a password reset link",
                description = """
 **Returns the SAME response whether or not the account exists**
                        (non-negotiable 5). Different responses would create an oracle for
                        discovering which addresses are registered.""")
    @ApiResponse(responseCode = HTTP_OK, description = """
            Constant response. Does not reveal whether the email exists. The `message` field is
            deprecated: the front builds the text itself and the field will be removed.""")
    @ApiResponse(responseCode = TOO_MANY, description = "`type`: `too-many-attempts`. Request limit per email.")
    @PostMapping("/password/reset")
    public Map<String, String> requestReset(@Valid @RequestBody OrganizationAuthRequests.Reset req) {
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        return Map.of("message", passwordService.requestReset(req.email(), organization));
    }

    /**
 * Sends the reset link to the verified backup mailbox.
 *
 * @param req the institutional address
 * @return the same acknowledgement regardless of account state or delivery
 */
    @Operation(summary = "Sends the password reset link to the verified backup mailbox",
            description = """
                    The body is the institutional address. The public response is constant and
                    contains no delivery status or masked destination.
                    Writing the backup address itself does not find the account.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Constant acknowledgement; delivery is conditional internally.")
    @ApiResponse(responseCode = TOO_MANY, description = "`type`: `too-many-attempts`.")
    @PostMapping("/password/reset/secondary")
    public SecondaryResetResponse requestSecondaryReset(@Valid @RequestBody OrganizationAuthRequests.Reset req) {
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        return passwordService.requestSecondaryReset(req.email(), organization);
    }

    /**
 * DEC-16: its OWN path. flujos §06 drew both halves as the same POST,
 * which is not implementable: a single @Valid cannot validate two DTOs.
 *
 * @param req the reset confirmation body (token + new password).
 */
    @Operation(summary = "Confirms the reset using the link token",
                description = """
                        Uses its own path rather than the same POST as `/password/reset` (DEC-16):
                        a single `@Valid` cannot validate two DTOs, and OpenAPI cannot describe
                        two schemas for one operation.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Password changed. The session is closed.")
    @ApiResponse(responseCode = BAD_REQUEST, description = """
             `type`: `invalid-code` (or `validation` if the body does not match the schema).
             The same error is returned for an expired, previously used, or nonexistent link,
             so the response never reveals whether the account exists. The frontend reset page
             branches on this type.""")
    @PostMapping("/password/reset/confirm")
    public void confirmReset(@Valid @RequestBody OrganizationAuthRequests.ResetConfirm req) {
        CredentialService.OrganizationContext organization = credentials.requireActiveOrganization(req.organizationSlug());
        passwordService.confirmReset(req.token(), req.newPassword(), organization);
    }
}
