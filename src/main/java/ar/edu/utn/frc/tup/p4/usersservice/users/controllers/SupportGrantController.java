package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.SupportAccessCookieWriter;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SupportGrantCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SupportGrantResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SupportSessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Private endpoints for temporary organization support access. */
@RestController
@RequestMapping("${app.api.private-path}/platform/support-grants")
@Tag(name = "Platform support grants", description = "Time-limited, audited organization support access.")
// Checkstyle requires parameter and return tags, exceeding PMD's Javadoc size cap for this endpoint.
@SuppressWarnings("PMD.CommentSize")
public class SupportGrantController {

    /** Grant use cases. */
    private final SupportGrantService grants;
    /** Writer for the support access cookie. */
    private final SupportAccessCookieWriter cookies;
    /** Resolver for trusted client metadata. */
    private final ClientContextResolver clientContext;

    /**
     * Creates the controller and its cookie/context helpers.
     *
     * @param grantService support grant use cases
     * @param cookieService support access cookie writer
     * @param clientContextResolver trusted client metadata resolver
     */
    public SupportGrantController(SupportGrantService grantService,
                                  SupportAccessCookieWriter cookieService,
                                  ClientContextResolver clientContextResolver) {
        this.grants = grantService;
        this.cookies = cookieService;
        this.clientContext = clientContextResolver;
    }

    /**
     * Creates a grant. Permission is checked through the configured adapter.
     *
     * @param principal authenticated gateway identity
     * @param request grant target, organization, reason and lifetime
     * @return the created support grant
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creates a time-limited organization support grant")
    public SupportGrantResponse create(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @Valid @RequestBody SupportGrantCreateRequest request) {
        return SupportGrantResponse.from(grants.create(requirePerson(principal), request.platformUserId(),
                request.organizationId(), request.reason(), request.expiresInSeconds()));
    }

    /**
     * Revokes the grant and its active support session.
     *
     * @param principal authenticated gateway identity
     * @param id grant identifier
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revokes a support grant")
    public void revoke(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        grants.revoke(requirePerson(principal), id);
    }

    /**
     * Issues a short-lived support access cookie for the grant owner.
     *
     * @param principal authenticated gateway identity
     * @param id grant identifier
     * @param request servlet request used for trusted client metadata
     * @param response servlet response receiving the access cookie
     * @return the access-session lifetime in seconds
     */
    @PostMapping("/{id}/session")
    @Operation(summary = "Issues a short-lived support access session")
    public SupportSessionResponse issueSession(@AuthenticationPrincipal GatewayPrincipal principal,
                                        @PathVariable UUID id,
                                        HttpServletRequest request,
                                        HttpServletResponse response) {
        if (principal == null || !principal.isPerson() || principal.sessionId() == null) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.accessDenied();
        }
        var issued = grants.issueSession(requirePerson(principal), id, clientContext.resolve(request),
                principal.sessionId());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookies.access(issued.accessToken(), issued.lifetime()).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh().toString());
        return new SupportSessionResponse(Math.max(1, issued.lifetime().toSeconds()));
    }

    /** Ends support and leaves the browser at platform login with no live refresh cookie.
     * @param principal authenticated support identity
     * @param response servlet response receiving expired session cookies
     */
    @PostMapping("/session/exit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Ends the current support session and returns to platform login")
    public void exitSupport(@AuthenticationPrincipal GatewayPrincipal principal, HttpServletResponse response) {
        if (principal == null || !principal.isPerson() || principal.sessionId() == null) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.accessDenied();
        }
        grants.endSupportSession(principal.id(), principal.sessionId());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearAccess().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRefresh().toString());
    }

    private UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.accessDenied();
        }
        return principal.id();
    }
}
