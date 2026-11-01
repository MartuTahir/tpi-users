package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessAccountResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessSourceResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CatalogueEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackWriteRequests;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.EffectivePermissionsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RolePackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccountKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionQueries;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.SystemPackOverrides;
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

/**
 * Packs, assignments, added permissions and denials. Any signed-in person may
 * call it; each operation checks the permission it needs and the rules of the
 * model, so a person without them gets the answer the rule gives.
 */
@Tag(name = "Permission administration", description = "Packs, assignments, added permissions and denials.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
@PreAuthorize("principal.isPerson()")
// Every operation is one short method; the class only translates and delegates.
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveImports", "PMD.CouplingBetweenObjects", "PMD.GodClass"})
public class PermissionAdminController {

    /** Writes. */
    private final PermissionAdministration administration;

    /** Reads. */
    private final PermissionQueries queries;

    /** Edits of the factory packs, per organization. */
    private final SystemPackOverrides systemPacks;

    /**
     * Creates the controller.
     *
     * @param permissionAdministration writes
     * @param permissionQueries reads
     * @param systemPackOverrides edits of the factory packs, per organization
     */
    public PermissionAdminController(PermissionAdministration permissionAdministration,
                                     PermissionQueries permissionQueries, SystemPackOverrides systemPackOverrides) {
        this.administration = permissionAdministration;
        this.queries = permissionQueries;
        this.systemPacks = systemPackOverrides;
    }

    /**
     * Lists the permissions a pack can hold, with their Spanish labels.
     *
     * @param p the signed-in person
     * @return the catalogue entries of the scope they administer
     */
    @Operation(summary = "Permissions that can be put in a pack")
    @GetMapping("/permissions/catalogue")
    public List<CatalogueEntryResponse> catalogue(@AuthenticationPrincipal GatewayPrincipal p) {
        return call(() -> queries.catalogue(p.id()).stream().map(PermissionAdminController::entry).toList());
    }

    /**
     * Lists the packs of the caller's organization and the system ones.
     *
     * @param p the signed-in person
     * @return the packs
     */
    @Operation(summary = "Packs available to the organization")
    @GetMapping("/packs")
    public List<PackResponse> packs(@AuthenticationPrincipal GatewayPrincipal p) {
        return call(() -> queries.packs(p.id()).stream().map(pack -> pack(queries.view(p.id(), pack))).toList());
    }

    /** Reads the factory pack associated with an organization role label.
     * @param p the signed-in person
     * @param role the role label
     * @return the role and its baseline pack
     */
    @Operation(summary = "Reads the permissions associated with a role label")
    @GetMapping("/permissions/roles/{role}")
    public RolePackResponse role(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable String role) {
        return call(() -> new RolePackResponse(role,
                pack(queries.view(p.id(), queries.rolePack(p.id(), role)))));
    }

    /** Reads the effective permissions of an account in the caller's scope.
     * @param p the signed-in person
     * @param userId the account
     * @return its effective permission snapshot
     */
    @Operation(summary = "Effective permissions of an account")
    @GetMapping("/access/{userId}/effective-permissions")
    public EffectivePermissionsResponse effective(@AuthenticationPrincipal GatewayPrincipal p,
                                                  @PathVariable UUID userId) {
        return call(() -> effectiveResponse(queries.effective(p.id(), userId)));
    }

    /**
     * Builds a pack.
     *
     * @param p the signed-in person
     * @param request the pack
     * @return the new pack
     */
    @Operation(summary = "Builds a pack of the organization")
    @PostMapping("/packs")
    @ResponseStatus(HttpStatus.CREATED)
    public PackResponse create(@AuthenticationPrincipal GatewayPrincipal p,
                               @Valid @RequestBody PackWriteRequests.Create request) {
        return call(() -> pack(administration.createPack(p.id(), request.name(), request.description(),
                request.permissions())));
    }

    /**
     * Copies a pack into a new custom pack.
     *
     * @param p the signed-in person
     * @param id the pack to copy
     * @param request name of the copy
     * @return the copy
     */
    @Operation(summary = "Copies a pack; the copy never counts as the administrator pack")
    @PostMapping("/packs/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    public PackResponse copy(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                             @Valid @RequestBody PackWriteRequests.Copy request) {
        return call(() -> pack(administration.copyPack(p.id(), id, request.name())));
    }

    /**
     * Replaces the permissions of a custom pack.
     *
     * @param p the signed-in person
     * @param id the pack
     * @param request the new permissions
     */
    @Operation(summary = "Replaces the permissions of a custom pack, or sets what a factory pack gives the organization")
    @PutMapping("/packs/{id}/permissions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void replace(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                        @Valid @RequestBody PackWriteRequests.Replace request) {
        call(() -> {
            if (systemPacks.isEditable(id)) {
                systemPacks.replace(p.id(), id, request.permissions());
            } else {
                administration.replacePackPermissions(p.id(), id, request.permissions());
            }
            return null;
        });
    }

    /**
     * Gives a factory pack back its factory permissions for the caller's organization.
     *
     * @param p the signed-in person
     * @param id the factory pack
     */
    @Operation(summary = "Drops the organization's customization of a factory pack")
    @DeleteMapping("/packs/{id}/permissions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetToFactory(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id) {
        call(() -> {
            systemPacks.reset(p.id(), id);
            return null;
        });
    }

    /** Selects or clears the organization role default for a custom pack.
     * @param p organization administrator
     * @param id pack identifier
     * @param request role selection
     * @return the updated pack
     */
    @Operation(summary = "Selects the organization role default for a custom pack")
    @PutMapping("/packs/{id}/default")
    public PackResponse selectDefault(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                                   @RequestBody PackWriteRequests.DefaultRole request) {
        return call(() -> pack(administration.selectOrganizationPackDefault(p.id(), id, request.defaultForRole())));
    }

    /**
     * Deletes a custom pack nobody holds.
     *
     * @param p the signed-in person
     * @param id the pack
     */
    @Operation(summary = "Deletes a custom pack that nobody holds")
    @DeleteMapping("/packs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id) {
        call(() -> {
            administration.deletePack(p.id(), id);
            return null;
        });
    }

    /**
     * Reads what an account was given.
     *
     * @param p the signed-in person
     * @param userId the account
     * @return its packs, added permissions and denials
     */
    @Operation(summary = "Packs, added permissions and denials of an account")
    @GetMapping("/access/{userId}")
    public AccessResponse access(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID userId) {
        return call(() -> {
            PermissionQueries.AccessView view = queries.access(p.id(), userId);
            return response(view, pack -> pack(queries.view(p.id(), pack)));
        });
    }

    /**
     * Gives a pack to an account.
     *
     * @param p the signed-in person
     * @param userId the account
     * @param packId the pack
     */
    @Operation(summary = "Gives a pack to an account")
    @PutMapping("/access/{userId}/packs/{packId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID userId,
                       @PathVariable UUID packId) {
        call(() -> {
            administration.assignPack(p.id(), userId, packId);
            return null;
        });
    }

    /**
     * Takes a pack away from an account.
     *
     * @param p the signed-in person
     * @param userId the account
     * @param packId the pack
     */
    @Operation(summary = "Takes a pack away from an account")
    @DeleteMapping("/access/{userId}/packs/{packId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unassign(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID userId,
                         @PathVariable UUID packId) {
        call(() -> {
            administration.unassignPack(p.id(), userId, packId);
            return null;
        });
    }

    /**
     * Adds a permission to, or denies it to, one account.
     *
     * @param p the signed-in person
     * @param userId the account
     * @param code the permission
     * @param request ALLOW or DENY
     */
    // The parse error of the effect is answered as a validation error; its cause adds nothing for the client.
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Operation(summary = "Adds a permission to an account or denies it; a denial always wins")
    @PutMapping("/access/{userId}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grant(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID userId,
                      @PathVariable String code, @Valid @RequestBody PackWriteRequests.Grant request) {
        UserPermissionGrant.Effect effect;
        try {
            effect = UserPermissionGrant.Effect.valueOf(request.effect());
        } catch (IllegalArgumentException e) {
            throw ApiException.validation("effect must be ALLOW or DENY");
        }
        call(() -> {
            if (effect == UserPermissionGrant.Effect.ALLOW) {
                administration.addPermission(p.id(), userId, code);
            } else {
                administration.denyPermission(p.id(), userId, code);
            }
            return null;
        });
    }

    /**
     * Removes the added or denied mark of a permission on one account.
     *
     * @param p the signed-in person
     * @param userId the account
     * @param code the permission
     */
    @Operation(summary = "Removes the added or denied mark of a permission on an account")
    @DeleteMapping("/access/{userId}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID userId,
                      @PathVariable String code) {
        call(() -> {
            administration.clearPermission(p.id(), userId, code);
            return null;
        });
    }

    // Turns a broken rule of the model into the answer that rule has; the rule is a signal, not a failure to trace.
    @SuppressWarnings("PMD.PreserveStackTrace")
    static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (PermissionRuleException e) {
            throw answer(e);
        }
    }

    // Each broken rule has its own answer; a missing resource and one of another organization look alike.
    static ApiException answer(PermissionRuleException e) {
        return switch (e.rule()) {
            case NOT_FOUND -> ApiException.routeNotFound();
            case MISSING_PERMISSION -> ApiException.accessDenied();
            case ESCALATION -> ApiException.permissionEscalation();
            case UNKNOWN_PERMISSION -> ApiException.unknownPermission();
            case WRONG_SCOPE -> ApiException.permissionWrongScope();
            case LAST_ORG_ADMIN -> ApiException.lastOrgAdmin();
            case LAST_PLATFORM_ADMIN -> ApiException.lastAdmin();
            case CONFLICT -> ApiException.permissionConflict();
            case PACK_NAME_TAKEN -> ApiException.permissionPackNameTaken();
        };
    }

    static CatalogueEntryResponse entry(PermissionCatalog.Entry entry) {
        return new CatalogueEntryResponse(entry.code(), entry.label(), entry.description(), entry.labelEn(),
                entry.descriptionEn(), entry.scope(), entry.service());
    }

    static AccessResponse response(PermissionQueries.AccessView view) {
        return response(view, PermissionAdminController::pack);
    }

    private static AccessResponse response(PermissionQueries.AccessView view,
                                           java.util.function.Function<PermissionPack, PackResponse> packMapper) {
        AccessAccountResponse account = new AccessAccountResponse(view.account().displayName(),
                view.account().email(), view.account().role(), view.account().status());
        java.util.Map<String, List<AccessSourceResponse>> sources = new java.util.TreeMap<>();
        view.sources().forEach((code, entries) -> sources.put(code, entries.stream()
                .map(source -> new AccessSourceResponse(source.type(), source.packId(), source.packName(),
                        source.effect())).toList()));
        return new AccessResponse(view.userId().toString(), view.packs().stream()
                .map(packMapper).toList(), view.extras().stream().sorted().toList(),
                view.denials().stream().sorted().toList(), account, sources);
    }

    private static EffectivePermissionsResponse effectiveResponse(
            ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService.Snapshot snapshot) {
        return new EffectivePermissionsResponse(snapshot.userId().toString(),
                snapshot.organizationId() == null ? null : snapshot.organizationId().toString(), snapshot.version(),
                snapshot.permissions().stream().sorted().toList());
    }

    static PackResponse pack(PermissionPack pack) {
        return pack(pack, pack.getPermissions(), null);
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private static PackResponse pack(PermissionQueries.PackView view) {
        return pack(view.pack(), view.permissions(), view.pack().getKind() == PermissionPack.Kind.SYSTEM
                && view.pack().getHolderKind() == AccountKind.ORGANIZATION ? view.customized() : null);
    }

    private static PackResponse pack(PermissionPack pack, java.util.Set<String> permissions, Boolean customized) {
        FactoryPack factory = factoryPack(pack);
        return new PackResponse(pack.getId().toString(), pack.getKey(), pack.getName(), pack.getDescription(),
                pack.getKind().name(), pack.getHolderKind().name(),
                pack.getOrganizationId() == null ? null : pack.getOrganizationId().toString(),
                pack.getCopiedFromPackId() == null ? null : pack.getCopiedFromPackId().toString(),
                permissions.stream().sorted().toList(),
                factory == null ? null : factory.nameEs(), factory == null ? null : factory.nameEn(),
                factory == null ? null : factory.descriptionEs(), factory == null ? null : factory.descriptionEn(),
                pack.getDefaultForRole(), customized);
    }

    private static FactoryPack factoryPack(PermissionPack pack) {
        if (pack.getOrganizationId() != null || pack.getKind() != PermissionPack.Kind.SYSTEM) {
            return null;
        }
        try {
            return FactoryPack.valueOf(pack.getKey());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
