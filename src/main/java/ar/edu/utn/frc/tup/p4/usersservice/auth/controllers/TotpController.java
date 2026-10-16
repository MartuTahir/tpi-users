package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.RecoveryCodesResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpDisableRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpSetupRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpSetupResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TotpStatusResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionManagementService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Signed-in management of the authenticator-app second factor: status, setup,
 * confirmation, recovery codes and turning it off. Only people may call it.
 */
@Tag(name = "TOTP")
@RestController
@RequestMapping("${app.api.private-path}/me/totp")
@PreAuthorize("principal.isPerson()")
public class TotpController {

    /** Where a failure to close the other sessions is reported. */
    private static final Logger LOG = LoggerFactory.getLogger(TotpController.class);

    /** Status code of a successful answer. */
    private static final String HTTP_OK = "200";

    /** Status code of a rejected request. */
    private static final String BAD_REQUEST = "400";

    /** Status code of a request that clashes with the account's state. */
    private static final String CONFLICT = "409";

    /** Status code of a caller that is over a limit. */
    private static final String TOO_MANY = "429";

    /** What every operation that can be locked out says about it. */
    private static final String TOO_MANY_ATTEMPTS = "`type`: `too-many-attempts`.";

    /** Secrets and recovery codes must never sit in a cache. */
    private static final CacheControl NO_STORE = CacheControl.noStore();

    /** The TOTP flows. */
    private final TotpService totp;

    /** The sessions of the caller. */
    private final SessionManagementService sessions;

    /**
     * Wires the controller to the TOTP service.
     *
     * @param totpService the TOTP flows
     * @param sessionManagement closes the other sessions when TOTP is turned on
     */
    public TotpController(TotpService totpService, SessionManagementService sessionManagement) {
        this.totp = totpService;
        this.sessions = sessionManagement;
    }

    /**
     * Reports where the caller stands with TOTP.
     *
     * @param principal the signed-in account
     * @return whether TOTP is on, whether a setup is pending and the codes left
     */
    @Operation(summary = "Reads the TOTP status of the caller",
            description = "Says whether the authenticator app is required at login, whether a setup "
                    + "is waiting for its first code and how many recovery codes are left.")
    @ApiResponse(responseCode = HTTP_OK, description = "The status.")
    @GetMapping
    public TotpStatusResponse status(@AuthenticationPrincipal GatewayPrincipal principal) {
        TotpService.Status status = totp.status(principal.id());
        return new TotpStatusResponse(status.enabled(), status.pending(), status.recoveryCodesRemaining());
    }

    /**
     * Issues a secret and the URI for its QR. TOTP stays off until the first code.
     *
     * @param principal the signed-in account
     * @param body the current password
     * @return the secret and the {@code otpauth://} URI, shown only here
     */
    @Operation(summary = "Starts the TOTP setup",
            description = """
                    Needs the current password on top of the session: with a stolen session alone
                    an attacker could enrol their own app and lock the owner out. Returns the secret
                    and the `otpauth://` URI to draw as a QR. This is the only time the secret leaves
                    the server. TOTP is NOT active yet: login keeps using the e-mail code until
                    `/confirm` proves the first code. Repeating this before confirming replaces the
                    pending secret. The response is `no-store`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "The secret and the URI.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `invalid-password`, or `validation`.")
    @ApiResponse(responseCode = CONFLICT,
            description = "`type`: `totp-already-active`, or `totp-setup-conflict` when two setups raced.")
    @ApiResponse(responseCode = TOO_MANY, description = TOO_MANY_ATTEMPTS)
    @PostMapping("/setup")
    public ResponseEntity<TotpSetupResponse> setup(@AuthenticationPrincipal GatewayPrincipal principal,
                                                   @Valid @RequestBody TotpSetupRequest body) {
        TotpService.Enrolment enrolment = totp.setup(principal.id(), body.password());
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new TotpSetupResponse(enrolment.secret(), enrolment.otpauthUri()));
    }

    /**
     * Proves the pending secret with its first code and turns TOTP on.
     *
     * @param principal the signed-in account
     * @param body the code the app shows
     * @return the recovery codes, shown only here
     */
    @Operation(summary = "Confirms the setup with the first code",
            description = """
                    Activates TOTP and returns ten recovery codes, the only time they are shown.
                    The code that confirms is spent: wait for the next one to log in.
                    Every other session of the account is closed and its refresh tokens are
                    revoked, so a session opened before TOTP does not outlive it; the current
                    one stays open. The response is `no-store`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "TOTP is active. The recovery codes.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `invalid-code`, or `validation`.")
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `totp-setup-required`.")
    @ApiResponse(responseCode = TOO_MANY, description = TOO_MANY_ATTEMPTS)
    @PostMapping("/confirm")
    public ResponseEntity<RecoveryCodesResponse> confirm(@AuthenticationPrincipal GatewayPrincipal principal,
                                                         @Valid @RequestBody TotpCodeRequest body) {
        List<String> codes = totp.confirm(principal.id(), body.code());
        closeOtherSessions(principal);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new RecoveryCodesResponse(codes));
    }

    /**
     * Turns TOTP off. Needs the password and a second factor.
     *
     * @param principal the signed-in account
     * @param body the password and an app code or a recovery code
     */
    @Operation(summary = "Turns TOTP off",
            description = """
                    Needs the current password and a second factor: a code from the app or a
                    recovery code. Nothing is deleted; the unused recovery codes stop working and
                    the next login goes back to the e-mail code. Sessions stay open.""")
    @ApiResponse(responseCode = "204", description = "TOTP is off.")
    @ApiResponse(responseCode = BAD_REQUEST,
            description = "`type`: `invalid-password` (not a 401: the session is fine), `invalid-code`, or `validation`.")
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `totp-not-active`.")
    @ApiResponse(responseCode = TOO_MANY, description = TOO_MANY_ATTEMPTS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping
    public void disable(@AuthenticationPrincipal GatewayPrincipal principal,
                        @Valid @RequestBody TotpDisableRequest body) {
        totp.disable(principal.id(), body.password(), body.code());
    }

    /**
     * Replaces the recovery codes. Only a code from the app is accepted.
     *
     * @param principal the signed-in account
     * @param body a code from the app
     * @return the new recovery codes, shown only here
     */
    @Operation(summary = "Replaces the recovery codes",
            description = """
                    Returns a new set of ten and invalidates the previous one. Needs a code from the
                    app, six digits: a recovery code cannot be used to make more recovery codes and is
                    refused as `validation` before it counts as an attempt. The response is `no-store`.""")
    @ApiResponse(responseCode = HTTP_OK, description = "The new recovery codes.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `invalid-code`, or `validation`.")
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `totp-not-active`.")
    @ApiResponse(responseCode = TOO_MANY, description = TOO_MANY_ATTEMPTS)
    @PostMapping("/recovery-codes")
    public ResponseEntity<RecoveryCodesResponse> regenerate(@AuthenticationPrincipal GatewayPrincipal principal,
                                                            @Valid @RequestBody TotpCodeRequest body) {
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new RecoveryCodesResponse(totp.regenerateRecoveryCodes(principal.id(), body.code())));
    }

    // Someone who turns TOTP on because they suspect the account may have a stolen
    // refresh token out there: gating only new logins would leave it working, so
    // the other sessions are closed and the one that confirms stays. This runs
    // after the activation committed, and the recovery codes are shown only once,
    // so a failure here must not eat the response that carries them: it is logged
    // and the person can close their sessions by hand.
    private void closeOtherSessions(GatewayPrincipal principal) {
        if (principal.sessionId() == null) {
            return;
        }
        try {
            sessions.closeOthers(principal.id(), principal.sessionId());
        } catch (RuntimeException e) {
            LOG.error("TOTP_OTHER_SESSIONS_NOT_CLOSED user={}", principal.id(), e);
        }
    }
}
