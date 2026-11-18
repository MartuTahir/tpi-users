package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Signed-in management of the personal access tokens a professor hands to an agent. Only a
 * person with a browser session may call it: an agent, which has no session, never can.
 */
@Tag(name = "Agent tokens", description = "Personal access tokens for a professor's agent.")
@RestController
@RequestMapping("${app.api.private-path}/auth/agent-tokens")
@SuppressWarnings("PMD.CommentSize")
public class AgentTokenController {

    /** Status code of a rejected request. */
    private static final String BAD_REQUEST = "400";

    /** Status code of a refused account. */
    private static final String FORBIDDEN = "403";

    /** Status code of a caller that is over a limit. */
    private static final String TOO_MANY = "429";

    /** The secret and the listing must never sit in a cache. */
    private static final CacheControl NO_STORE = CacheControl.noStore();

    /** The token flows. */
    private final AgentTokenService agentTokens;

    /**
     * Creates the controller.
     *
     * @param agentTokenService the token flows
     */
    public AgentTokenController(AgentTokenService agentTokenService) {
        this.agentTokens = agentTokenService;
    }

    /**
     * Creates a token. Needs the password and, when the account has TOTP, a second factor.
     *
     * @param principal the signed-in professor
     * @param body label, client, scopes, lifetime, password and second factor
     * @return the token with its secret, shown only here
     */
    @Operation(summary = "Creates an agent token",
            description = """
                    Needs the current password and, when the account has an authenticator app, a code
                    from it or a recovery code. Only an active, onboarded professor of an organization
                    qualifies. The secret is in the response once and never again; the response is
                    `no-store`. At most five tokens can be active at the same time.""")
    @ApiResponse(responseCode = "201", description = "The token, with its secret.")
    @ApiResponse(responseCode = BAD_REQUEST,
            description = "`type`: `invalid-password` (not a 401: the session is fine), `invalid-code`, or `validation`.")
    @ApiResponse(responseCode = FORBIDDEN, description = "`type`: `agent-account-ineligible` or `access-denied`.")
    @ApiResponse(responseCode = "409", description = "`type`: `conflict` (the limit of active tokens).")
    @ApiResponse(responseCode = TOO_MANY, description = "`type`: `too-many-attempts`.")
    @PostMapping
    public ResponseEntity<AgentTokenCreateResponse> create(@AuthenticationPrincipal GatewayPrincipal principal,
                                                           @Valid @RequestBody AgentTokenCreateRequest body) {
        requirePersonWithSession(principal);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE)
                .body(agentTokens.create(principal.id(), body));
    }

    /**
     * Lists the professor's tokens.
     *
     * @param principal the signed-in professor
     * @return the tokens, newest first, without secret or hash
     */
    @Operation(summary = "Lists the caller's agent tokens")
    @ApiResponse(responseCode = "200", description = "The tokens, newest first.")
    @ApiResponse(responseCode = FORBIDDEN, description = "`type`: `agent-account-ineligible` or `access-denied`.")
    @GetMapping
    public ResponseEntity<List<AgentTokenSummaryResponse>> list(@AuthenticationPrincipal GatewayPrincipal principal) {
        requirePersonWithSession(principal);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(agentTokens.list(principal.id()));
    }

    /**
     * Revokes a token. Repeating the request is safe.
     *
     * @param principal the signed-in professor
     * @param patId the token to revoke
     * @return no content once the token cannot be exchanged and its marker is gone
     */
    @Operation(summary = "Revokes an agent token",
            description = "The session is enough: revoking is the safe direction. Idempotent.")
    @ApiResponse(responseCode = "204", description = "The token is revoked.")
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found` (not the caller's token, or unknown).")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`; retry, the token cannot be exchanged anyway.")
    @DeleteMapping("/{pat_id}")
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable("pat_id") UUID patId) {
        requirePersonWithSession(principal);
        agentTokens.revoke(principal.id(), patId);
        return ResponseEntity.noContent().build();
    }

    // A principal that is not a person, or has no session, is the wrong kind of caller: an agent
    // arrives as a person without a session id. 403, not 401: a 401 would send the user to login.
    private static void requirePersonWithSession(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson() || principal.id() == null
                || principal.sessionId() == null || principal.sessionId().isBlank()) {
            throw ApiException.accessDenied();
        }
    }
}
