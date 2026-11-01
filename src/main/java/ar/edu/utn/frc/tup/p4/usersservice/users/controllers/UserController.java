package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminContactResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminDeactivationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CreateUserRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OnboardingRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitAuthorResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RoleChangeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.util.function.SingletonSupplier;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** REST endpoints for the caller's own account and for user administration. */
@Tag(name = "Users",
     description = "Own account, profiles, and user administration.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class UserController {

    /** Response code shared by every successful operation in this controller. */
    private static final String OK = "200";
    /** Page size used when directory search is requested without an explicit size. */
    private static final int DEFAULT_DIRECTORY_PAGE_SIZE = 20;

    /** Forbidden response code documented by restricted operations. */
    private static final String FORBIDDEN = "403";

    /** Legacy role kept during the permission transition. */
    private static final String ADMIN_ROLE = "ADMIN";

    /** Legacy management role kept during the permission transition. */
    private static final String GESTOR_ROLE = "GESTOR";

    /** Logger for the lost release race; it never receives user data. */
    private static final Logger LOG = LoggerFactory.getLogger(UserController.class);

    /** Use case layer this controller delegates every operation to. */
    private final UserService users;

    /** Checks persisted user ownership against trusted gateway context. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * @param userService use case layer this controller delegates to
     * @param resourceOrganizationGuard checks persisted ownership
     */
    public UserController(UserService userService, OrganizationResourceGuard resourceOrganizationGuard) {
        this.users = userService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Exempt from all four gates. This route tells the person WHY access is
     * blocked: if a gate intercepted it, the account would be a black box and
     * the frontend could not explain the block.
     * @param p the authenticated caller
     * @return the caller's own account
     */
    @Operation(summary = "The complete current account",
               description = """
                        Exempt from all FOUR gates, and the only route exempt for this reason: it
                        tells the person WHY access is blocked. If a gate intercepted it, the
                        account would be a black box and the frontend could not explain the block.

                        Inspect `accountStatus`, `mustChangePassword`, and `firstLogin` to determine
                        which screen to show before allowing access to the rest of the application.

                        `password_changed_at` is `null` both for an account that never changed its
                        password since sign-up AND for one that changed it before this field existed
                        (the date cannot be reconstructed). Do not read `null` as "never changed".

                        `secondary_email` is the backup address, or `null` when there is none.
                        `secondary_email_verified` is true only after that mailbox confirmed the link.

                        `google_linked` is true when a Google account is linked, and `google_email` is
                        the address Google reported. While linked, that address is also the backup
                        address. Google's own account id is never returned.

                        `git_link_required` is the effective rule and only means something for a
                        STUDENT (always false for other roles): true only while an ADMIN requires
                        the link AND some Git provider is configured. When it is false the tour alone
                        finishes onboarding, and a student left pending by an earlier requirement is
                        released by this very call.""")
    @ApiResponse(responseCode = OK, description = "The current account, including email and legajo.")
    // DEC-T04/B4: exempt from TERMS too - it is how the frontend discovers
    // that the gate is pending in the first place (non-negotiable 4).
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @GetMapping("/me")
    public UserMeResponse me(@AuthenticationPrincipal GatewayPrincipal p) {
        UUID organizationId = organizationGuard.requireReadableOwnAccount(p);
        // Read at most once per request, and only if the release or the answer needs it.
        Supplier<Boolean> linkRequired = SingletonSupplier.of(() -> users.gitLinkRequired(organizationId));
        try {
            users.releaseOnboardingIfReady(p.id(), linkRequired);
        } catch (ObjectOptimisticLockingFailureException e) {
            // Another request changed the row first, most likely the same release.
            LOG.debug("ONBOARDING_RELEASE_LOST_RACE userId={}", p.id());
        } catch (DataAccessException | TransactionException e) {
            // Best effort: the read below must not depend on the release having worked.
            LOG.warn("ONBOARDING_RELEASE_FAILED userId={} cause={}", p.id(), e.getClass().getSimpleName());
        }
        return users.me(p.id(), organizationId, linkRequired);
    }

    /**
     * Exit of the onboarding tour step. NOT exempt from TERMS: the gate order
     * puts TERMS before ONBOARDING (gates.guard.ts), so exempting it too
     * would let a direct API call skip acceptance (DEC-T01).
     * @param p the authenticated caller
     * @param r the tour completion flag
     */
    @Operation(summary = "Confirms the guided tour",
               description = """
                        Marks the guided tour as completed. Exempt from both fine-grained gates
                        (PASSWORD and ONBOARDING). With GitHub linking enabled this does NOT clear
                        `firstLogin` by itself — a successful provider link is also required
                        (DEC-GL-14). When GitHub is disabled, the tour alone is enough (DEC-GL-05).

                        Body: `{ "tour_ok": true }` only. Username and avatar are no longer accepted
                        (DEC-GL-11, DEC-GL-21).""")
    @ApiResponse(responseCode = OK, description = "Tour recorded. The onboarding gate may still block until GitHub is linked.")
    @SkipAccountGate({SkipAccountGate.Gate.PASSWORD, SkipAccountGate.Gate.ONBOARDING})
    @PatchMapping("/me/onboarding")
    public void onboarding(@AuthenticationPrincipal GatewayPrincipal p,
                           @Valid @RequestBody OnboardingRequest r) {
        UUID organizationId = organizationGuard.requireWritableOwnAccount(p);
        users.completeOnboarding(p.id(), organizationId, r.tourOk());
    }

    /**
     * Returns another person's profile, with fields scoped to the caller.
     * @param p the authenticated caller
     * @param authentication the caller's authorities
     * @param id the account whose profile is requested
     * @return the profile fields visible to the caller
     */
    @Operation(summary = "Another person's profile, scoped to the caller's role",
               description = """
                        `{id}` is the account id or its `public_ref`, the opaque reference that a public
                        URL uses so that it does not carry the id.
                        What any classmate can see: name, GitHub username, and avatar. An ADMIN
                        caller additionally gets `email`, `legajo` and `account_status` — the same
                        fields the ADMIN directory exposes. A service caller with
                        `users.legajo.read` also gets `legajo`; its `email` and `account_status`
                        remain `null`. Without that scope, `legajo` is `null`. PROFESSOR and
                        GESTOR continue to receive `null` for all three fields. Use `/me` for the
                        caller's OWN account.""")
    @ApiResponse(responseCode = OK, description = "Profile, scoped to the caller's role.")
    @ApiResponse(responseCode = FORBIDDEN, description = """
            `type`: `access-denied`. A service token without the `users.profile.read` scope, or a
            STUDENT caller (CA2: a STUDENT never reaches this endpoint, not even for their own id —
            `/me` is what returns their own data).""")
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found`.")
    @GetMapping("/profile/{id}")
    // A person: any classmate, which is what this endpoint is for. A SERVICE:
    // only with the scope the token was issued for.
    //
    // Until now nothing checked the scope anywhere in this service — it was
    // validated on issue, signed, propagated as X-Service-Scopes and turned
    // into a GrantedAuthority by GatewayIdentityFilter, and then never read.
    // It happened to be harmless only because ScopeCatalog has a single
    // issuable scope, so every service token carried exactly this one. The day
    // a second one exists, a token issued for `cursos.*` would walk into this
    // endpoint unless somebody had added this line first.
    @PreAuthorize("principal.isPerson() or hasAuthority('users.profile.read')")
    @RequirePermission(value = "users.full-profile.read",
            legacyRoles = {ADMIN_ROLE}, serviceScopes = {"users.profile.read"})
    public ProfileResponse profile(@AuthenticationPrincipal GatewayPrincipal p,
                                   Authentication authentication,
                                   @PathVariable String id) {
        UUID target = users.resolveId(id);
        UUID organizationId = organizationGuard.requireProfileTarget(p, target);
        boolean serviceCanReadLegajo = !p.isPerson() && authentication.getAuthorities().stream()
                .anyMatch(authority -> "users.legajo.read".equals(authority.getAuthority()));
        return users.profile(p.isPerson() ? p.id() : null, target, serviceCanReadLegajo, organizationId);
    }

    /**
     * Returns GitHub author metadata to a service with the dedicated scope.
     *
     * @param id id of the account whose author metadata is requested
     * @param p trusted gateway service caller
     * @return GitHub username and primary verified author email, when
     * available
     */
    @Operation(summary = "GitHub author identity for a service",
               description = "Returns only the GitHub username and captured primary verified email. "
                       + "Older links and accounts without a GitHub link have null author fields.")
    @ApiResponse(responseCode = OK, description = "GitHub author identity for the requested account.")
    @ApiResponse(responseCode = FORBIDDEN, description = """
            `type`: `access-denied`. Requires role MS and `users.git-author.read`.
            """)
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found`.")
    @GetMapping("/profile/{id}/git-author")
    @PreAuthorize("hasRole('MS') and hasAuthority('users.git-author.read')")
    @RequirePermission(value = "users.git-author.read",
            serviceScopes = {"users.git-author.read"})
    public GitAuthorResponse gitAuthor(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id) {
        UUID organizationId = organizationGuard.requireProfileTarget(p, id);
        return users.gitAuthor(id, organizationId);
    }

    /**
     * Staff directory, optionally searched and paginated.
     * @param p the authenticated caller, used to scope a GESTOR or PROFESSOR view
     * @param q an optional search term for names, e-mail, or legajo
     * @param page zero-based page index when paging is requested
     * @param size page size when paging is requested
     * @return the legacy list or one page of accounts visible to the caller's role
     */
    @Operation(summary = "Lists accounts visible to the caller",
               description = """
                        With no `q`, `page`, or `size`, preserves the legacy JSON array. Supplying
                        any of them returns a page object with `items`, `page`, `size`,
                        `total_elements`, and `total_pages`. `q` matches first/last name, e-mail,
                        or legajo, case-insensitively; each item includes name, e-mail, role, and
                        account status. `page` is zero-based and `size` is 1..100.
                        `users.users.read` or `users.directory.read` is required; a holder of only
                        the directory permission sees PROFESSOR and GESTOR rows. The role scope
                        applies in either form.

                        ACTIVE accounts only, newest first.

                        ADMIN sees the complete directory. GESTOR and PROFESSOR see only
                        PROFESSOR/GESTOR accounts, never ADMIN or STUDENT.

                        Each row carries avatar_url, a presigned read URL valid for one hour
                        (null without a photo): do not store or cache it.""")
    @ApiResponse(responseCode = OK, description = "Legacy array or a page when search/paging is requested.",
            content = @Content(schema = @Schema(oneOf = {UserListPageResponse.class,
                    UserListItemResponse[].class})))
    @GetMapping
    @RequirePermission(value = "users.directory.read", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, "PROFESSOR"})
    public Object list(@AuthenticationPrincipal GatewayPrincipal p,
                       @RequestParam(required = false) String q,
                       @RequestParam(required = false) Integer page,
                       @RequestParam(required = false) Integer size) {
        UUID organizationId = organizationGuard.requireReadableOrganization(p);
        if (q == null && page == null && size == null) {
            return users.list(p.id(), organizationId);
        }
        return users.searchDirectory(p.id(), organizationId, q,
                page == null ? 0 : page, size == null ? DEFAULT_DIRECTORY_PAGE_SIZE : size);
    }

    /**
     * Administrators a staff member can contact from the chat (DEC-57).
     * @param p the authenticated caller, excluded from the answer
     * @return the other active administrators of the caller's organization
     */
    @Operation(summary = "Administrators to contact from the staff chat (ADMIN/GESTOR/PROFESSOR)",
               description = """
                        ACTIVE, non-deleted ADMIN accounts of the caller's organization (platform
                        accounts see platform administrators) except the caller, ordered by
                        `last_names`, `first_names`, `id`. Not paginated; empty is `[]`.
                        Only `id`, `first_names`, `last_names`. People only (DEC-57).""")
    @ApiResponse(responseCode = OK, description = "The other active administrators, names only.")
    @ApiResponse(responseCode = FORBIDDEN, description = "`type`: `access-denied`. A STUDENT, or a service token.")
    @GetMapping("/admin-contacts")
    @RequirePermission(value = "users.directory.read", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, "PROFESSOR"})
    public List<AdminContactResponse> adminContacts(@AuthenticationPrincipal GatewayPrincipal p) {
        return users.adminContacts(p.id(), organizationGuard.requireReadableOrganization(p));
    }

    /**
     * Requires the create permission; the service also protects the last ADMIN.
     * Creates only ADMIN accounts (see CreateUserRequest); GESTOR and
     * PROFESSOR come in through the whitelist.
     * @param p the authenticated ADMIN performing the creation
     * @param r the new ADMIN's data
     * @return the id of the created account
     */
    @Operation(summary = "Creates an ADMIN (ADMIN)",
               description = """
                        **Creates ADMIN only.** PROFESSOR and STUDENT enter only through the
                        whitelist plus self-registration: an ADMIN creating them directly with a
                        password would leave them in `PENDING_EMAIL` without an activation link,
                        making the account impossible to activate.

                        The account starts with a forced password change and pending onboarding.""")
    @ApiResponse(responseCode = OK, description = "Created. Returns the `id`.")
    @ApiResponse(responseCode = "409", description = "`type`: `duplicate-email`.")
    @PostMapping
    @RequirePermission(value = "users.users.create", legacyRoles = {ADMIN_ROLE})
    public Map<String, String> create(@AuthenticationPrincipal GatewayPrincipal p,
                                      @Valid @RequestBody CreateUserRequest r) {
        UUID organizationId = organizationGuard.requireWritableOrganizationActor(p);
        return Map.of("id", users.create(p.id(), r.firstNames(), r.lastNames(), r.email(),
                r.password(), organizationId).toString());
    }

    /**
     * Layer 1 here, layer 2 (a GESTOR may only touch PROFESSOR/GESTOR) in
     * the service.
     * @param p the authenticated caller, reauthenticated inside {@code req}
     * @param id id of the account to deactivate
     * @param req current password, a fresh 2FA code, and the target's username
     */
    @Operation(summary = "Deactivates an account (ADMIN/GESTOR)",
               description = """
                        LOGICAL deactivation: nothing is physically deleted (non-negotiable 6).

                        Requires complete reauthentication in the body, **whatever the target's
                        role** (`RF-ROL-06`, SPEC §16.3): the current password, a FRESH 2FA code,
                        and the target's username typed by hand. The code is the one the screen
                        requests immediately before, and it is single-use — one challenge buys
                        exactly one deactivation.

                        The reinforcement is about who is ASKING, so it does not depend on the
                        target: a stolen session deactivating fifty STUDENT accounts is not a
                        smaller incident than one deactivating a single ADMIN.

                        Two distinct defensive layers: the annotation checks the role, and the
                        service checks whether the operation would leave the platform without an
                        active ADMIN or whether a GESTOR is trying to deactivate someone outside
                        the PROFESSOR/GESTOR scope (neither ADMIN nor STUDENT). An ADMIN also cannot
                        deactivate their own account.

                        On success all sessions owned by the target are closed and an
                        `ACCOUNT_DEACTIVATED` event goes out on `users.events`.""")
    @ApiResponse(responseCode = OK, description = "Account deactivated.")
    @ApiResponse(responseCode = "400", description = """
            `type`: `invalid-code`. The 2FA code is wrong or expired. Ask for a new one; five
            failures within an hour discard the challenge.""")
    @ApiResponse(responseCode = "401", description = "`type`: `invalid-credentials`. Reauthentication failed.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. A GESTOR attempted to exceed the PROFESSOR/GESTOR scope.")
    @ApiResponse(responseCode = "409", description = """
            `type`: `last-admin`. The platform cannot be left without an active ADMIN.""")
    @DeleteMapping("/{id}")
    @RequirePermission(value = "users.users.write", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE})
    public void deactivate(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                           @Valid @RequestBody AdminDeactivationRequest req) {
        UUID organizationId = organizationGuard.requireWritableTarget(p, id);
        users.deactivate(p.id(), id, req, organizationId);
    }

    /**
     * Changes an account's role. Same two-layer defense as {@link #deactivate}.
     * @param p the authenticated caller
     * @param id id of the account whose role is being changed
     * @param req the new role
     */
    @Operation(summary = "Changes an account role (ADMIN/GESTOR)",
               description = """
                        The same two defensive layers as deactivation: demoting the last active
                        ADMIN would leave the platform without an administrator, so the service
                        blocks it even when an ADMIN requests it.

                        A GESTOR can move PROFESSOR/GESTOR accounts only between those two roles:
                        it cannot modify an ADMIN account or grant ADMIN, and it cannot modify or
                        create STUDENT accounts this way.

                        On success all sessions owned by the target are closed, so a token issued
                        under the previous role stops being accepted and the next login carries
                        the new one.""")
    @ApiResponse(responseCode = OK, description = "Role changed.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. A GESTOR attempted to exceed the PROFESSOR/GESTOR scope.")
    @ApiResponse(responseCode = "409", description = "`type`: `last-admin`.")
    @PatchMapping("/{id}/role")
    @RequirePermission(value = "users.roles.write", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE})
    public void changeRole(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                           @Valid @RequestBody RoleChangeRequest req) {
        UUID organizationId = organizationGuard.requireWritableTarget(p, id);
        users.changeRole(p.id(), id, req.role(), organizationId);
    }
}
