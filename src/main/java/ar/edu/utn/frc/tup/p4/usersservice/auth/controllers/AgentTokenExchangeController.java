package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenExchangeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenExchangeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AgentTokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public exchange of an agent personal access token for a short-lived agent JWT. */
@Tag(name = "Agent tokens", description = "Personal access tokens for a professor's agent.")
@RestController
@RequestMapping("${app.api.public-path}/auth/agent-tokens")
public class AgentTokenExchangeController {

    /** The JWT must never sit in a cache. */
    private static final CacheControl NO_STORE = CacheControl.noStore();

    /** The token flows. */
    private final AgentTokenService agentTokens;

    /**
     * Creates the controller.
     *
     * @param agentTokenService the token flows
     */
    public AgentTokenExchangeController(AgentTokenService agentTokenService) {
        this.agentTokens = agentTokenService;
    }

    /**
     * Exchanges a secret for an agent JWT.
     *
     * @param body the secret
     * @return the JWT and its metadata
     */
    @Operation(summary = "Exchanges an agent token for a short-lived JWT",
            description = """
                    Public, because the secret is the credential. Whatever the reason a token cannot
                    be exchanged (unknown, revoked, expired, owner no longer eligible) the answer is
                    the same 401. The JWT lives ten minutes at most and never outlives the token.""")
    @ApiResponse(responseCode = "200", description = "The agent JWT.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`.")
    @ApiResponse(responseCode = "401", description = "`type`: `agent-token-invalid`.")
    @ApiResponse(responseCode = "429", description = "`type`: `too-many-attempts`.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`; nothing was issued.")
    @PostMapping("/exchange")
    public ResponseEntity<AgentTokenExchangeResponse> exchange(@Valid @RequestBody AgentTokenExchangeRequest body) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(agentTokens.exchange(body.pat()));
    }
}
