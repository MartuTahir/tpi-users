package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CatalogueEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackWriteRequests;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RolePackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionQueries;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Platform-scope reads for permission administration. */
@RestController
@RequestMapping("${app.api.private-path}")
@PreAuthorize("principal.isPerson()")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@Tag(name = "Platform permissions", description = "Platform permission catalogue and packs.")
public class PlatformPermissionAdminController {

    /** Permission catalogue and factory-pack queries. */
    private final PermissionQueries queries;

    /** Platform pack writes. */
    private final PermissionAdministration administration;

    /**
     * Creates the platform permission read controller.
     *
     * @param permissionQueries platform catalogue and pack queries
     * @param permissionAdministration pack writes
     */
    public PlatformPermissionAdminController(PermissionQueries permissionQueries,
                                             PermissionAdministration permissionAdministration) {
        this.queries = permissionQueries;
        this.administration = permissionAdministration;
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

    /**
     * Creates a custom platform pack.
     *
     * @param principal platform actor
     * @param request pack details
     * @return the created pack
     */
    @PostMapping("/platform/packs")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creates a custom platform permission pack")
    public PackResponse create(@AuthenticationPrincipal GatewayPrincipal principal,
                               @Valid @RequestBody PackWriteRequests.Create request) {
        return call(() -> PermissionAdminController.pack(administration.createPlatformPack(principal.id(),
                request.key(), request.name(), request.description(), request.permissions())));
    }

    /**
     * Updates the name and description of a custom platform pack.
     *
     * @param principal platform actor
     * @param id pack identifier
     * @param request new metadata
     * @return the updated pack
     */
    @PutMapping("/platform/packs/{id}")
    @Operation(summary = "Updates a custom platform permission pack")
    public PackResponse update(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                               @Valid @RequestBody PackWriteRequests.Update request) {
        return call(() -> PermissionAdminController.pack(administration.updatePlatformPack(principal.id(), id,
                request.name(), request.description())));
    }

    /**
     * Replaces the permissions of a custom platform pack.
     *
     * @param principal platform actor
     * @param id pack identifier
     * @param request replacement permissions
     */
    @PutMapping("/platform/packs/{id}/permissions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Replaces the permissions of a custom platform pack")
    public void replace(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                        @Valid @RequestBody PackWriteRequests.Replace request) {
        call(() -> {
            administration.replacePlatformPackPermissions(principal.id(), id, request.permissions());
            return null;
        });
    }

    /**
     * Soft-deletes a custom platform pack that nobody holds.
     *
     * @param principal platform actor
     * @param id pack identifier
     */
    @DeleteMapping("/platform/packs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Deletes an unassigned custom platform permission pack")
    public void delete(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        call(() -> {
            administration.deletePlatformPack(principal.id(), id);
            return null;
        });
    }

    /**
     * Selects or clears the platform role default for a custom pack.
     *
     * @param principal platform actor
     * @param id pack identifier
     * @param request role selection
     * @return the updated pack
     */
    @PutMapping("/platform/packs/{id}/default")
    @Operation(summary = "Selects the platform role default for a custom pack")
    public PackResponse selectDefault(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                   @RequestBody PackWriteRequests.DefaultRole request) {
        return call(() -> PermissionAdminController.pack(administration.selectPlatformPackDefault(principal.id(), id,
                request.defaultForRole())));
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
