package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.BasePackHistoryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CatalogueEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.BasePackAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The base packs every organization starts from, edited by the platform. Reads need
 * {@code platform.access.read}; edits need {@code platform.base-packs.write}.
 */
@RestController
@RequestMapping("${app.api.private-path}")
@PreAuthorize("principal.isPerson()")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@Tag(name = "Platform base packs", description = "Permissions of the system packs every organization starts from.")
@SuppressWarnings("PMD.CommentSize")
public class PlatformBasePackController {

    /** How the history names each operation. */
    private static final Map<String, String> ACTIONS = Map.of(BasePackAdministration.ADDED, "ADDED",
            BasePackAdministration.REMOVED, "REMOVED", FactoryPackSeeder.SEEDED, "SEEDED");

    /** Base pack reads and edits. */
    private final BasePackAdministration basePacks;

    /**
     * Creates the controller.
     *
     * @param basePackAdministration base pack reads and edits
     */
    public PlatformBasePackController(BasePackAdministration basePackAdministration) {
        this.basePacks = basePackAdministration;
    }

    /**
     * Lists the base packs with their permissions.
     *
     * @param principal platform actor
     * @return the base packs
     */
    @GetMapping("/platform/base-packs")
    @Operation(summary = "Base packs and their permissions")
    public List<PackResponse> packs(@AuthenticationPrincipal GatewayPrincipal principal) {
        return call(() -> basePacks.packs(principal.id()).stream().map(PermissionAdminController::pack).toList());
    }

    /**
     * Lists every permission a base pack can draw from.
     *
     * @param principal platform actor
     * @return the whole catalogue, of both scopes
     */
    @GetMapping("/platform/base-packs/catalogue")
    @Operation(summary = "Permissions a base pack can hold, of both scopes")
    public List<CatalogueEntryResponse> catalogue(@AuthenticationPrincipal GatewayPrincipal principal) {
        return call(() -> basePacks.catalogue(principal.id()).stream().map(PermissionAdminController::entry).toList());
    }

    /**
     * Lists the latest changes to the base packs.
     *
     * @param principal platform actor
     * @param limit how many entries, at most 200
     * @return the entries, newest first
     */
    @GetMapping("/platform/base-packs/history")
    @Operation(summary = "Latest changes to the base packs")
    public List<BasePackHistoryResponse> history(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @RequestParam(name = "limit", defaultValue = "50") int limit) {
        return call(() -> basePacks.history(principal.id(), limit).stream()
                .map(entry -> new BasePackHistoryResponse(entry.id().toString(), entry.packKey(), entry.code(),
                        ACTIONS.getOrDefault(entry.operation(), entry.operation()),
                        entry.actorId() == null ? null : entry.actorId().toString(), entry.actorName(), entry.at()))
                .toList());
    }

    /**
     * Adds a permission to a base pack.
     *
     * @param principal platform actor
     * @param key the base pack
     * @param code the permission
     */
    @PutMapping("/platform/base-packs/{key}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Adds a permission to a base pack; ADMIN and ORG_ADMIN change together")
    public void add(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable String key,
                    @PathVariable String code) {
        call(() -> {
            basePacks.add(principal.id(), key, code);
            return null;
        });
    }

    /**
     * Removes a permission from a base pack.
     *
     * @param principal platform actor
     * @param key the base pack
     * @param code the permission
     */
    @DeleteMapping("/platform/base-packs/{key}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Removes a permission from a base pack; ADMIN and ORG_ADMIN change together")
    public void remove(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable String key,
                       @PathVariable String code) {
        call(() -> {
            basePacks.remove(principal.id(), key, code);
            return null;
        });
    }

    // A code outside the catalogue is a malformed request here: the path names it, there is no body to correct.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (PermissionRuleException e) {
            if (e.rule() == PermissionRuleException.Rule.UNKNOWN_PERMISSION) {
                throw ApiException.unknownBasePackPermission();
            }
            throw PermissionAdminController.answer(e);
        }
    }
}
