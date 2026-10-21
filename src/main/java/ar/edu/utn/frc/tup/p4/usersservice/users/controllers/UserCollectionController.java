package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserCollectionService;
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

/** Additive paginated user directory endpoint. */
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Users")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class UserCollectionController {
    /** Paged directory use case. */
    private final UserCollectionService directory;

    /** @param service directory use case */
    public UserCollectionController(UserCollectionService service) {
        this.directory = service;
    }

    /**
     * Lists a filtered directory page; overrides must retain permission authorization.
     * @param principal authenticated caller and trusted organization scope
     * @param parameters reviewed filters, ordering and paging
     * @return filtered visible directory and database totals
     */
    @GetMapping("/paged")
    @PreAuthorize("@usersAuthorization.allowed(authentication, 'users.users.read')")
    @Operation(summary = "Filtered user directory page", description = "Zero-based pages; UTC semi-open date ranges; literal search. "
            + "Sort: createdAt, name, email, status. Defaults: size 20, createdAt DESC with ID tie breaker. "
            + "Status accepts repeated/comma-separated values: trim tokens, ignore empties and deduplicate in first-seen order. "
            + "No nonempty tokens means no selection. Unknown states are invalid; total raw category input is limited to 255 characters. "
            + "Invalid parameters and out-of-range pages return validation Problem Details (400).")
    public CollectionPageResponse<UserListItemResponse> list(@AuthenticationPrincipal GatewayPrincipal principal,
                                                            @RequestParam MultiValueMap<String, String> parameters) {
        return directory.list(principal.id(), principal.organizationId(), parameters);
    }
}
