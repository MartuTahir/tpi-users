package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.EffectivePermissionsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PackWriteRequests;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformAccountService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.function.Supplier;

/** Platform account lifecycle and access endpoints. */
@RestController
@RequestMapping("${app.api.private-path}/platform/accounts")
@PreAuthorize("principal.isPerson()")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@Tag(name = "Platform accounts", description = "Platform account lifecycle and access administration.")
public class PlatformAccountController {

    /** Platform account lifecycle and access service. */
    private final PlatformAccountService accounts;

    /**
     * Creates the platform account controller.
     *
     * @param platformAccountService platform account lifecycle operations
     */
    public PlatformAccountController(PlatformAccountService platformAccountService) {
        this.accounts = platformAccountService;
    }

    /** Lists platform accounts.
     * @param principal authenticated platform operator
     * @param q optional name or e-mail search term
     * @param page zero-based page index
     * @param size page size
     * @return a page of accounts
     */
    @GetMapping
    @Operation(summary = "Lists platform accounts",
               description = """
                       Searches first name, last name, or e-mail when `q` is supplied. `page` is
                       zero-based and `size` is 1..100. Results include account name, e-mail, role,
                       and status, and remain limited to the platform namespace.""")
    public PlatformAccountPageResponse list(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return accounts.list(requirePerson(principal), q, page, size);
    }

    /** Creates a platform account with a forced password change.
     * @param principal authenticated platform operator
     * @param request account data
     * @return account id and one-time temporary password
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creates a platform account")
    public PlatformAccountCreateResponse create(@AuthenticationPrincipal GatewayPrincipal principal,
                                                @Valid @RequestBody PlatformAccountCreateRequest request) {
        return accounts.create(requirePerson(principal), request);
    }

    /** Suspends one platform account.
     * @param principal authenticated platform operator
     * @param id account identifier
     */
    @PostMapping("/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Suspends a platform account")
    public void suspend(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        call(() -> {
            accounts.suspend(requirePerson(principal), id);
            return null;
        });
    }

    /** Reactivates one platform account; old sessions remain closed.
     * @param principal authenticated platform operator
     * @param id account identifier
     */
    @PostMapping("/{id}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Reactivates a platform account")
    public void reactivate(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        call(() -> {
            accounts.reactivate(requirePerson(principal), id);
            return null;
        });
    }

    /** Reads packs, direct grants and denials for one platform account.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @return the account's explicit grants
     */
    @GetMapping("/{id}/access")
    @Operation(summary = "Reads platform account access grants")
    public AccessResponse access(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        return call(() -> {
            var view = accounts.access(requirePerson(principal), id);
            return PermissionAdminController.response(view);
        });
    }

    /** Reads effective permissions for a platform account.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @return calculated effective permissions
     */
    @GetMapping("/{id}/effective-permissions")
    @Operation(summary = "Reads effective permissions of a platform account")
    public EffectivePermissionsResponse effective(@AuthenticationPrincipal GatewayPrincipal principal,
                                                  @PathVariable UUID id) {
        return call(() -> response(accounts.effective(requirePerson(principal), id)));
    }

    /** Assigns a platform-scope pack.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @param packId pack identifier
     */
    @PutMapping("/{id}/packs/{packId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Assigns a platform permission pack")
    public void assignPack(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                           @PathVariable UUID packId) {
        call(() -> {
            accounts.assignPack(requirePerson(principal), id, packId);
            return null;
        });
    }

    /** Removes a platform-scope pack.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @param packId pack identifier
     */
    @DeleteMapping("/{id}/packs/{packId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Removes a platform permission pack")
    public void removePack(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                           @PathVariable UUID packId) {
        call(() -> {
            accounts.unassignPack(requirePerson(principal), id, packId);
            return null;
        });
    }

    /** Adds or denies a platform permission.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @param code permission code
     * @param request effect to apply
     */
    @PutMapping("/{id}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Allows or denies a direct platform permission")
    public void grant(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                      @PathVariable String code, @Valid @RequestBody PackWriteRequests.Grant request) {
        UserPermissionGrant.Effect effect = switch (request.effect()) {
            case "ALLOW" -> UserPermissionGrant.Effect.ALLOW;
            case "DENY" -> UserPermissionGrant.Effect.DENY;
            default -> null;
        };
        if (effect == null) {
            throw ApiException.validation("effect must be ALLOW or DENY");
        }
        call(() -> {
            accounts.grant(requirePerson(principal), id, code, effect);
            return null;
        });
    }

    /** Clears a direct platform permission.
     * @param principal authenticated platform operator
     * @param id account identifier
     * @param code permission code
     */
    @DeleteMapping("/{id}/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Clears a direct platform permission")
    public void clear(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                      @PathVariable String code) {
        call(() -> {
            accounts.clear(requirePerson(principal), id, code);
            return null;
        });
    }

    private UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }

    private static EffectivePermissionsResponse response(EffectivePermissionService.Snapshot snapshot) {
        return new EffectivePermissionsResponse(snapshot.userId().toString(), null, snapshot.version(),
                snapshot.permissions().stream().sorted().toList());
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (PermissionRuleException exception) {
            throw PermissionAdminController.answer(exception);
        }
    }
}
