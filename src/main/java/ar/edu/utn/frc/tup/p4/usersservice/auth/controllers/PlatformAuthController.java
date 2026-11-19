package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.GoogleLoginRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ResetConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ResetRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondaryResetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyTwoFactorRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Public password and second-factor entry for platform accounts. */
// Checkstyle requires a tag for every constructor dependency, exceeding PMD's comment size cap.
@SuppressWarnings("PMD.CommentSize")
@RestController
@RequestMapping("${app.api.public-path}/platform")
public final class PlatformAuthController {

    /** Authentication flow used by platform accounts. */
    private final AuthService auth;
    /** Password recovery flow used by platform accounts. */
    private final PasswordService passwords;
    /** Cookie builder for issued session tokens. */
    private final SessionCookieService cookies;
    /** Resolves the network and browser details for a session. */
    private final ClientContextResolver clientContext;
    /** Issues the browser device cookie on a successful login. */
    private final DeviceCookieService deviceCookies;
    /** DEC-56: reads and writes the per-user trusted-device cookie. */
    private final TrustedDeviceCookieService trustedCookies;

    /** Maximum accepted size of a refresh token cookie. */
    private static final int MAX_REFRESH_TOKEN_LENGTH = 4096;

    /**
     * Creates public platform authentication routes.
     *
     * @param authService authentication flow
     * @param passwordService password recovery flow
     * @param cookieService session cookie builder
     * @param contextResolver client address and browser resolver
     * @param deviceCookieService device cookie builder
     * @param trustedDeviceCookieService trusted-device cookie builder
     */
    @SuppressWarnings("PMD.CommentSize")
    public PlatformAuthController(AuthService authService, PasswordService passwordService,
                                  SessionCookieService cookieService, ClientContextResolver contextResolver,
                                  DeviceCookieService deviceCookieService,
                                  TrustedDeviceCookieService trustedDeviceCookieService) {
        this.auth = authService;
        this.passwords = passwordService;
        this.cookies = cookieService;
        this.clientContext = contextResolver;
        this.deviceCookies = deviceCookieService;
        this.trustedCookies = trustedDeviceCookieService;
    }

    /** Starts password login for a platform account.
     *
     * @param request validated account credentials
     * @param incoming HTTP request used to read client details and trusted cookies
     * @param outgoing HTTP response used to set session and trusted-device cookies
     * @return the second-factor challenge or a trusted-device session
     */
    @Operation(summary = "Platform account login", description = "Starts password login for a platform account.")
    @PostMapping("/login")
    public Object login(@Valid @RequestBody LoginRequest request, HttpServletRequest incoming,
                        HttpServletResponse outgoing) {
        ClientContext client = clientContext.resolve(incoming);
        LoginResult result = auth.login(request.email(), request.password(), null, request.forced(),
                trustedCookies.transport(incoming, outgoing), client);
        return switch (result) {
            case LoginResult.Challenge challenge -> challenge.response();
            case LoginResult.Session session -> {
                cookies.writeTo(outgoing, session.tokens(), SessionCookieService.Namespace.PLATFORM);
                deviceCookies.write(outgoing, client);
                yield SessionResponse.from(session.tokens(), true);
            }
        };
    }

    /** Sends a platform login code through an alternate channel.
     *
     * @param request challenge and requested delivery channel
     * @return delivery details for the new code
     */
    @PostMapping("/2fa/alternate")
    public AlternateCodeResponse alternate(@Valid @RequestBody AlternateCodeRequest request) {
        return auth.sendAlternateCode(request.challengeId(), request.channel());
    }

    /** Verifies a platform login code and issues session cookies.
     *
     * @param request challenge and code
     * @param incoming HTTP request used to read client details
     * @param outgoing HTTP response used to set session cookies
     * @return session metadata
     */
    @PostMapping("/2fa/verify")
    public SessionResponse verify(@Valid @RequestBody VerifyTwoFactorRequest request,
                                  HttpServletRequest incoming, HttpServletResponse outgoing) {
        ClientContext client = clientContext.resolve(incoming);
        VerifyResult verified = auth.verifyTwoFactor(request.challengeId(), request.code(), null, client,
                request.rememberDevice(), trustedCookies.transport(incoming, outgoing));
        cookies.writeTo(outgoing, verified.tokens(), SessionCookieService.Namespace.PLATFORM);
        deviceCookies.write(outgoing, client);
        return SessionResponse.from(verified.tokens(), verified.trustedDevice());
    }

    /** Rotates the refresh cookie for a platform account session.
     *
     * @param refreshToken the refresh cookie value, or {@code null} when absent
     * @param outgoing the response used to issue the replacement cookies
     * @return session metadata for the refreshed pair
     */
    @PostMapping("/refresh")
    public SessionResponse refresh(
            @CookieValue(name = SessionCookieService.PLATFORM_REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletResponse outgoing) {
        if (refreshToken == null || refreshToken.isBlank() || refreshToken.length() > MAX_REFRESH_TOKEN_LENGTH) {
            throw ApiException.sessionClosed();
        }
        TokenResponse tokens = auth.refresh(refreshToken, null);
        cookies.writeTo(outgoing, tokens, SessionCookieService.Namespace.PLATFORM);
        return SessionResponse.from(tokens);
    }

    /** Signs in a platform account with an already linked Google identity.
     *
     * @param request Google identity credential
     * @param incoming HTTP request used to read client details
     * @param outgoing HTTP response used to set session cookies
     * @return the second-factor challenge, or the session of a trusted device
     */
    @PostMapping("/google")
    public Object google(@Valid @RequestBody GoogleLoginRequest request,
                         HttpServletRequest incoming, HttpServletResponse outgoing) {
        ClientContext client = clientContext.resolve(incoming);
        LoginResult result = auth.loginWithGoogle(request.credential(), client,
                trustedCookies.transport(incoming, outgoing));
        return switch (result) {
            case LoginResult.Challenge challenge -> challenge.response();
            case LoginResult.Session session -> {
                cookies.writeTo(outgoing, session.tokens(), SessionCookieService.Namespace.PLATFORM);
                deviceCookies.write(outgoing, client);
                yield SessionResponse.from(session.tokens(), true);
            }
        };
    }

    /** Requests a platform password reset link with a constant response.
     *
     * @param request email address to recover
     * @return anti-enumeration response message
     */
    @PostMapping("/password/reset")
    public Map<String, String> requestReset(@Valid @RequestBody ResetRequest request) {
        return Map.of("message", passwords.requestReset(request.email()));
    }

    /** Requests a reset link through the verified secondary address.
     *
     * @param request platform account email address
     * @return the same acknowledgement regardless of account state or delivery
     */
    @PostMapping("/password/reset/secondary")
    public SecondaryResetResponse requestSecondaryReset(@Valid @RequestBody ResetRequest request) {
        return passwords.requestSecondaryReset(request.email());
    }

    /** Confirms a platform password reset and closes its current session.
     *
     * @param request link token and new password
     */
    @PostMapping("/password/reset/confirm")
    public void confirmReset(@Valid @RequestBody ResetConfirmRequest request) {
        passwords.confirmReset(request.token(), request.newPassword());
    }
}
