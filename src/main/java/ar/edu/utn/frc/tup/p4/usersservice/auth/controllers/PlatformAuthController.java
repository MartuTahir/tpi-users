package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AlternateCodeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.GoogleLoginRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ResetConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ResetRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondaryResetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyTwoFactorRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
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
     */
    @SuppressWarnings("PMD.CommentSize")
    public PlatformAuthController(AuthService authService, PasswordService passwordService,
                                  SessionCookieService cookieService, ClientContextResolver contextResolver,
                                  DeviceCookieService deviceCookieService) {
        this.auth = authService;
        this.passwords = passwordService;
        this.cookies = cookieService;
        this.clientContext = contextResolver;
        this.deviceCookies = deviceCookieService;
    }

    /** Starts password login for a platform account.
     *
     * @param request validated account credentials
     * @return the second-factor challenge
     */
    @Operation(summary = "Platform account login", description = "Starts password login for a platform account.")
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return auth.login(request.email(), request.password());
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
        TokenResponse tokens = auth.verifyTwoFactor(request.challengeId(), request.code(), client);
        cookies.writeTo(outgoing, tokens);
        deviceCookies.write(outgoing, client);
        return SessionResponse.from(tokens);
    }

    /** Rotates the refresh cookie for a platform account session.
     *
     * @param refreshToken the refresh cookie value, or {@code null} when absent
     * @param outgoing the response used to issue the replacement cookies
     * @return session metadata for the refreshed pair
     */
    @PostMapping("/refresh")
    public SessionResponse refresh(
            @CookieValue(name = SessionCookieService.REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletResponse outgoing) {
        if (refreshToken == null || refreshToken.isBlank() || refreshToken.length() > MAX_REFRESH_TOKEN_LENGTH) {
            throw ApiException.sessionClosed();
        }
        TokenResponse tokens = auth.refresh(refreshToken, null);
        cookies.writeTo(outgoing, tokens);
        return SessionResponse.from(tokens);
    }

    /** Signs in a platform account with an already linked Google identity.
     *
     * @param request Google identity credential
     * @param incoming HTTP request used to read client details
     * @param outgoing HTTP response used to set session cookies
     * @return session metadata
     */
    @PostMapping("/google")
    public SessionResponse google(@Valid @RequestBody GoogleLoginRequest request,
                                 HttpServletRequest incoming, HttpServletResponse outgoing) {
        ClientContext client = clientContext.resolve(incoming);
        TokenResponse tokens = auth.loginWithGoogle(request.credential(), client);
        cookies.writeTo(outgoing, tokens);
        deviceCookies.write(outgoing, client);
        return SessionResponse.from(tokens);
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
