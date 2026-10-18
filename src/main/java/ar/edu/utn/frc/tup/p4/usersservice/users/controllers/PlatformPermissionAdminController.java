package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CatalogueEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RolePackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionQueries;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.function.Supplier;

/** Platform-scope reads for permission administration. */
@RestController
@RequestMapping("${app.api.private-path}")
@PreAuthorize("principal.isPerson()")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@Tag(name = "Platform permissions", description = "Platform permission catalogue and factory packs.")
public class PlatformPermissionAdminController {

    /** Permission catalogue and factory-pack queries. */
    private final PermissionQueries queries;

    /**
     * Creates the platform permission read controller.
     *
     * @param permissionQueries platform catalogue and pack queries
     */
    public PlatformPermissionAdminController(PermissionQueries permissionQueries) {
        this.queries = permissionQueries;
    }

    /** Lists platform catalogue entries.
     * @param principal platform actor
     * @return platform permissions
     */
    @GetMapping("/platform/permissions/catalogue")
    @Operation(summary = "Platform permission catalogue")
    public List<CatalogueEntryResponse> catalogue(@AuthenticationPrincipal GatewayPrincipal principal) {
        return call(() -> queries.catalogue(principal.id()).stream()
                .map(PermissionAdminController::entry).toList());
    }

    /** Lists platform-scope factory packs with all permission codes.
     * @param principal platform actor
     * @return platform packs
     */
    @GetMapping("/platform/packs")
    @Operation(summary = "Platform-scope permission packs")
    public List<PackResponse> packs(@AuthenticationPrincipal GatewayPrincipal principal) {
        return call(() -> queries.platformPacks(principal.id()).stream()
                .map(PermissionAdminController::pack).toList());
    }

    /** Reads the factory pack for a platform role label.
     * @param principal platform actor
     * @param role platform role
     * @return role and pack details
     */
    @GetMapping("/platform/permissions/roles/{role}")
    @Operation(summary = "Platform role permission effect")
    public RolePackResponse role(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable String role) {
        return call(() -> new RolePackResponse(role,
                PermissionAdminController.pack(queries.rolePack(principal.id(), role))));
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (PermissionRuleException exception) {
            throw PermissionAdminController.answer(exception);
        }
    }
}
