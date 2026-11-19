package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ClientCredentialsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.ServiceClientService;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Issues credentials for machine-to-machine communication. */
@Tag(name = "Service tokens",
     description = "Issues tokens for OTHER microservices, not for people.")
@RestController
@RequestMapping("${app.api.public-path}/auth")
public class TokenController {

    /** The only grant type this endpoint supports. */
    private static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";

    /** Service responsible for validating clients and issuing tokens. */
    private final ServiceClientService clients;

    /** Token lifetime configuration. */
    private final JwtProperties jwt;

    /**
     * Creates the service-token controller.
     *
     * @param clientService service-client operations
     * @param jwtProperties token configuration
     */
    public TokenController(ServiceClientService clientService, JwtProperties jwtProperties) {
        this.clients = clientService;
        this.jwt = jwtProperties;
    }

    /**
     * Issues a short-lived token for an authenticated service client.
     * Overrides must preserve client validation and the configured lifetime.
     *
     * @param request client credentials and requested token permissions
     * @return token details for the authenticated service
     */
    @Operation(summary = "Issues a service token (client_credentials)",
                description = """
                        For MACHINE-TO-MACHINE communication between platform microservices.
                        A person never uses this endpoint; their flow is
                        `/auth/login` + `/auth/2fa/verify`.

                        The token includes a `scope` and an `audience`, which the gateway
                        translates into `X-Service-Id` / `X-Service-Scopes` headers for the
                        destination. It is deliberately short-lived (`users.jwt.service-ttl`,
                        five minutes by default).

                        `grant_type` accepts only `client_credentials`. Any other value produces
                        400, not 501: the request is outside this endpoint's contract, rather
                        than an unimplemented feature. Assessment scopes are issued only through
                        `/auth/assessment-tokens` and are rejected here. An optional `on_behalf_of`
                        UUID is accepted only for clients granted the internal
                        `users.authz.on-behalf-of` client scope, and the actor account must be active.
                        An optional `organization_id` adds a signed `org_id` claim only when the
                        generated client registry permits the audience and all requested scopes.""")
    @ApiResponse(responseCode = "200", description = """
             Token issued. The body contains `access_token`, `token_type` (`Bearer`), and
             `expires_in` in seconds.""")
    @ApiResponse(responseCode = "400", description = """
             `type`: `validation`. Unsupported `grant_type`, empty `scope`, or a `scope` or
             `audience` that is not enabled for the client, or an `on_behalf_of` request from a
             client without delegation grant or for a non-active actor. Assessment scopes are not
             available through `client_credentials`.""",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
    @ApiResponse(responseCode = "401", description = """
             `type`: `invalid-credentials`. Incorrect `client_id` or `client_secret`. The same
             response is returned for an unknown client and an incorrect secret.""",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
    @PostMapping("/token")
    public Map<String, Object> token(@Valid @RequestBody ClientCredentialsRequest request) {
        if (!GRANT_CLIENT_CREDENTIALS.equals(request.grantType())) {
            throw ApiException.invalidValue("Unsupported grantType: " + ApiException.reflected(request.grantType()),
                    "grant_type", List.of(GRANT_CLIENT_CREDENTIALS));
        }

        String token = clients.issueServiceToken(
                request.clientId(),
                request.clientSecret(),
                request.scope(),
                request.audience(),
                request.onBehalfOf(),
                request.organizationId());
        // From the config, NOT a literal: with a hardcoded 300 the response
        // keeps claiming five minutes after someone raises users.jwt.service-ttl,
        // and the client caches a token past its exp on the word of this field.
        return Map.of(
                "access_token", token,
                "token_type", "Bearer",
                "expires_in", jwt.serviceTtl().toSeconds());
    }
}
