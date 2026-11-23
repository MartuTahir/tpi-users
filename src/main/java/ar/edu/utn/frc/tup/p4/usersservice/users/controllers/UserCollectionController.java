package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserCollectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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
    @RequirePermission(value = "users.directory.read", legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR"})
    @Operation(summary = "Filtered user directory page", description = "Zero-based pages; UTC semi-open date ranges; literal search. "
            + "Filters: q, legajo, status, role, createdFrom, createdTo. "
            + "Sort: createdAt, name, email, status, role. Defaults: size 20, createdAt DESC with ID tie breaker. "
            + "Status and role accept repeated/comma-separated values: trim tokens, ignore empties and deduplicate in first-seen order. "
            + "No nonempty tokens means no selection. Unknown states or roles are invalid (role names are upper case: ADMIN, GESTOR, "
            + "PROFESSOR, STUDENT); total raw category input is limited to 255 characters per parameter. "
            + "Role sorts by its persisted name (ADMIN, GESTOR, PROFESSOR, STUDENT), not by privilege level. "
            + "Deactivated accounts are soft-deleted: they are listed only when status includes DEACTIVATED, never otherwise. "
            + "Role only narrows what the caller may already see: ADMIN sees every account, GESTOR and PROFESSOR only GESTOR and "
            + "PROFESSOR accounts, so asking them for another role returns an empty page, never a 403 or hidden rows. "
            + "Each row carries avatar_url, a presigned read URL valid for one hour (null without a photo): do not store or cache it. "
            + "Invalid parameters and out-of-range pages return validation Problem Details (400).")
    public CollectionPageResponse<UserListItemResponse> list(@AuthenticationPrincipal GatewayPrincipal principal,
                                                            @RequestParam MultiValueMap<String, String> parameters) {
        return directory.list(principal.id(), principal.organizationId(), parameters);
    }
}
