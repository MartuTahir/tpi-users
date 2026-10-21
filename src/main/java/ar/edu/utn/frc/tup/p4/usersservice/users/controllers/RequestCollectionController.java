package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RequestSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RequestCollectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Additive pages and summary for the existing request review queue. */
@RestController
@RequestMapping("${app.api.private-path}/whitelist/requests")
@Tag(name = "Whitelist")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@PreAuthorize("@usersAuthorization.allowed(authentication, 'users.whitelist-requests.read')")
public class RequestCollectionController {
    /** Filtered request reads. */
    private final RequestCollectionService requests;

    /** @param service request collection service */
    public RequestCollectionController(RequestCollectionService service) {
        requests = service;
    }

    /**
     * Lists the filtered review queue for the trusted organization.
     * @param principal authenticated caller and organization scope
     * @param parameters reviewed filters, ordering and paging
     * @return flat public page
     */
    @GetMapping("/paged")
    @Operation(summary = "Filtered request review page", description = """
            Page defaults to 0 and size to 20 (configurable, maximum 100). Filters: literal email, persisted status,
            requestedBy UUID and UTC createdFrom/To, expiresFrom/To, resolvedFrom/To (inclusive/exclusive).
            Sort: createdAt (default DESC), email, status, expiresAt, resolvedAt; direction asc or desc.
            Status tokens are trimmed, empties ignored and values deduplicated in first-seen order. No nonempty
            tokens means no selection; unknown states and total raw input over 255 characters are invalid.
            Invalid input and out-of-range pages return validation Problem Details (400).""")
    public CollectionPageResponse<WhitelistRequestResponse> list(@AuthenticationPrincipal GatewayPrincipal principal,
                                                                @RequestParam MultiValueMap<String, String> parameters) {
        return requests.list(principal.id(), principal.organizationId(), parameters);
    }

    /**
     * Counts filtered requests for the trusted organization.
     * @param principal authenticated caller and organization scope
     * @param parameters the same filters as the page, without paging or ordering
     * @return whole-dataset persisted-state counts
     */
    @GetMapping("/summary")
    @Operation(summary = "Filtered request state counts", description = """
            Applies the same filters as /paged and counts the entire matching dataset by persisted state.
            Status parsing matches /paged: trim tokens, ignore empties and deduplicate in first-seen order.
            No nonempty tokens means no selection; unknown states or total raw input over 255 characters return 400.
            Overdue PENDING requests remain PENDING until the existing expiration process updates them.
            Paging and ordering parameters are rejected with validation Problem Details (400).""")
    public RequestSummaryResponse summary(@AuthenticationPrincipal GatewayPrincipal principal,
                                          @RequestParam MultiValueMap<String, String> parameters) {
        return requests.summary(principal.id(), principal.organizationId(), parameters);
    }
}
