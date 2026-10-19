package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkCallbackRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkStartResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitProviderLinkView;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClientRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GitProviderLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The two-step linking flow (SPEC-git-provider-linking §3).
 *
 * `start` hands the browser a consent URL plus a single-use {@code state};
 * `callback` redeems the provider grant and persists the link. GET and DELETE
 * complete the lifecycle and are exempt from PASSWORD and ONBOARDING (DEC-54),
 * so the onboarding screen can show the current link and correct it. Errors
 * are never 401: a bad callback is not a dead session (non-negotiable 3).
 */
// The flow description (SPEC-git-provider-linking) exceeds the 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Tag(name = "Git provider links", description = "Links the account to a git hosting provider (OAuth).")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/me/git-links")
public class GitProviderLinkController {

    /** Number of random bytes used to create an OAuth state value. */
    private static final int STATE_BYTES = 24;
    /** Cryptographically secure generator for single-use OAuth state values. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Applies provider-link persistence and account rules. */
    private final GitProviderLinkService links;
    /** Resolves enabled provider adapters. */
    private final GitProviderClientRegistry registry;
    /** Stores and atomically consumes single-use OAuth state. */
    private final EphemeralTokenService ephemeral;
    /** Lifetime of an unconsumed OAuth state value. */
    private final Duration stateTtl;

    /**
     * Creates the two-step provider-link controller.
     *
     * @param linkService provider-link application service
     * @param clientRegistry enabled provider-client registry
     * @param tokenService single-use state storage
     * @param configuredStateTtl lifetime of provider-link state values
     */
    public GitProviderLinkController(GitProviderLinkService linkService,
                                     GitProviderClientRegistry clientRegistry,
                                     EphemeralTokenService tokenService,
                                     @Value("${users.git-providers.github.state-ttl:PT5M}")
                                     Duration configuredStateTtl) {
        this.links = linkService;
        this.registry = clientRegistry;
        this.ephemeral = tokenService;
        this.stateTtl = configuredStateTtl;
    }

    // Step 1. POST, not GET: it allocates single-use state, so a cross-site
    // <img> must not be able to trigger it. With an active link it answers
    // 409 immediately, without sending anyone to the provider (DEC-GL-18).
    /**
     * Allocates single-use state and returns a consent URL unless an active
     * link already exists (DEC-GL-18).
     *
     * @param p authenticated person starting the flow
     * @param provider provider name from the request path
     * @return provider consent URL containing a new single-use state
     */
    @Operation(summary = "Starts the provider linking flow",
            description = "Returns the provider consent URL. Exit of the onboarding gate, "
                    + "exempt from PASSWORD and ONBOARDING (both, non-negotiable 4). NOT exempt "
                    + "from TERMS: the gate order puts TERMS before ONBOARDING, so this is only "
                    + "reachable once terms are already accepted.")
    @ApiResponse(responseCode = "200", description = "Consent URL issued.")
    @ApiResponse(responseCode = "409", description = "`type`: `provider-already-linked`.")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    @PostMapping("/{provider}/start")
    public GitLinkStartResponse start(@AuthenticationPrincipal GatewayPrincipal p,
                                      @PathVariable String provider) {
        UUID userId = requirePerson(p);
        GitProvider gp = parseProvider(provider);
        boolean alreadyLinked = links.listActive(userId).stream()
                .anyMatch(v -> v.provider() == gp);
        if (alreadyLinked) {
            throw ApiException.providerAlreadyLinked(gp);
        }

        // Reject a disabled provider before storing state, or each attempt
        // leaves a gitlink key in Redis until the state expires.
        GitProviderClient client = registry.require(gp);
        byte[] raw = new byte[STATE_BYTES];
        RANDOM.nextBytes(raw);
        // The provider rides in the echoed state. Bitbucket's COOP header
        // drops sessionStorage on the way back, so the callback reads it here.
        String state = HexFormat.of().formatHex(raw) + "." + gp.name();
        // DEC-GL-09: plain "userId:provider" — no JSON until a third field is needed.
        ephemeral.save("gitlink:" + state, userId + ":" + gp.name(), stateTtl);
        return new GitLinkStartResponse(client.authorizationUrl(state).toString());
    }

    /**
     * Consumes the single-use state before redeeming and persisting the grant.
     *
     * @param p authenticated person completing the flow
     * @param provider provider name from the request path
     * @param body provider authorization code and single-use state
     * @return the newly linked provider and provider username
     */
    @Operation(summary = "Completes the provider linking flow",
            description = "Redeems the provider grant and persists the link. A successful link "
                    + "with the tour done clears first_login (DEC-GL-14). Same gate exemptions as start.")
    @ApiResponse(responseCode = "200", description = "Linked.")
    @ApiResponse(responseCode = "409", description = "`type`: `provider-already-linked`, "
            + "`provider-account-taken` or, for a STUDENT GitHub link, `github-email-mismatch` "
            + "(the verified GitHub e-mail does not match the account e-mail).")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    @PostMapping("/{provider}/callback")
    // The normalisation to invalid-link-state and provider-unavailable is
    // deliberate: chaining the cause would put the stored state, the provider
    // response or the authorization code in the log, and would change the
    // problem type the client sees. The ApiException passthrough exists so a
    // domain error does not fall into the RuntimeException catch below and come
    // out as a different HTTP status.
    @SuppressWarnings({"PMD.PreserveStackTrace", "PMD.AvoidRethrowingException"})
    public GitLinkResponse callback(@AuthenticationPrincipal GatewayPrincipal p,
                                    @PathVariable String provider,
                                    @Valid @RequestBody GitLinkCallbackRequest body) {
        UUID callerId = requirePerson(p);
        GitProvider gp = parseProvider(provider);
        registry.require(gp);

        // Step 2, in the non-negotiable order of §3.1. The state is consumed
        // FIRST (DEC-GL-22): any later failure still burns it, so a state is
        // one attempt, never an oracle to probe. The userId comes from the
        // state; the X-* headers only confirm it (DEC-GL-03). A mismatch is
        // 409, never 401 (DEC-GL-16).
        String saved = ephemeral.consume("gitlink:" + body.state())
                .orElseThrow(ApiException::invalidLinkState);
        int sep = saved.lastIndexOf(':');
        if (sep < 0) {
            throw ApiException.invalidLinkState();
        }
        UUID stateUser;
        try {
            stateUser = UUID.fromString(saved.substring(0, sep));
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidLinkState();
        }
        // A stored value that does not name a known provider is a corrupt
        // state, not an unsupported provider: 400 invalid-link-state (§3.5 #4).
        GitProvider stateProvider;
        try {
            stateProvider = GitProvider.valueOf(saved.substring(sep + 1).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidLinkState();
        }
        if (stateProvider != gp) {
            throw ApiException.invalidLinkState();
        }
        if (!stateUser.equals(callerId)) {
            throw ApiException.linkUserMismatch();
        }

        GitProviderIdentity identity;
        try {
            identity = registry.require(gp).exchange(body.code());
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw ApiException.providerUnavailable(gp);
        }
        links.link(stateUser, gp, identity);
        return new GitLinkResponse(gp, identity.username());
    }

    // Corrective half of the linking lifecycle, exempted like start/callback
    // (DEC-54): during onboarding the student must be able to remove a wrong
    // or legacy link before linking the right account. Unlinking advances no
    // state and reads nothing: it cannot bypass a gate.
    /**
     * Removes an active provider link; exempt from PASSWORD and ONBOARDING so
     * the onboarding screen can correct a wrong link (DEC-54).
     *
     * @param p authenticated person whose provider link is removed
     * @param provider provider name from the request path
     * @return an empty response with status 204
     */
    @Operation(summary = "Unlinks the provider account",
            description = "Exempt from PASSWORD and ONBOARDING (DEC-54): the corrective half of the "
                    + "linking lifecycle must work while onboarding is pending.")
    @ApiResponse(responseCode = "204", description = "Unlinked.")
    @ApiResponse(responseCode = "404", description = "`type`: `provider-not-linked`.")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    @DeleteMapping("/{provider}")
    public ResponseEntity<Void> unlink(@AuthenticationPrincipal GatewayPrincipal p,
                                       @PathVariable String provider) {
        links.unlink(requirePerson(p), parseProvider(provider));
        return ResponseEntity.noContent().build();
    }

    // DEC-54 amends DEC-GL-13 for the read: the onboarding screen has to show
    // the current link (or the empty list) to guide the student; it returns
    // only the caller's own links and changes nothing.
    /**
     * Lists active provider links; exempt from PASSWORD and ONBOARDING so the
     * onboarding screen can render the current link state (DEC-54).
     *
     * @param p authenticated person whose links are requested
     * @return active provider links, or an empty list when none exist
     */
    @Operation(summary = "Lists the active provider links",
            description = "Exempt from PASSWORD and ONBOARDING (DEC-54): the onboarding screen "
                    + "needs the current link state. Returns only the caller's own links.")
    @ApiResponse(responseCode = "200", description = "Active links (empty when none).")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    @GetMapping
    public List<GitProviderLinkView> list(@AuthenticationPrincipal GatewayPrincipal p) {
        return links.listActive(requirePerson(p));
    }

    /**
     * The {provider} path segment is parsed by NAME. Unknown values are 400
     * provider-not-supported — never a conversion 500 or the generic 404 (§3.3).
     *
     * @param raw provider name from the request path
     * @return parsed provider
     */
    // Normalised to provider-not-supported on purpose: the cause carries the
    // raw value the caller sent.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private GitProvider parseProvider(String raw) {
        try {
            return GitProvider.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw ApiException.providerNotSupported();
        }
    }

    /**
     * 403, not 401: the identity is present but of the wrong kind (a service
     * token has no account to link). Same rule as AuthPrivateController.
     *
     * @param p gateway principal to validate
     * @return identifier of the authenticated person
     */
    private UUID requirePerson(GatewayPrincipal p) {
        if (p == null || !p.isPerson() || p.id() == null) {
            throw ApiException.accessDenied();
        }
        return p.id();
    }
}
