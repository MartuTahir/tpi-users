package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountCreateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionQueries;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PlatformAdminGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Platform account lifecycle and permission administration. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class PlatformAccountService {

    /** Number of random bytes used to create temporary account passwords. */
    private static final int TEMPORARY_PASSWORD_BYTES = 32;

    /** Cryptographically secure source for one-time temporary passwords. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Maximum number of accounts returned by one listing request. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Maximum number of characters accepted in an account search. */
    private static final int MAX_SEARCH_TERM_LENGTH = 100;

    /** Computes effective permissions for platform operators. */
    private final EffectivePermissionService permissionCalculator;

    /** Platform account persistence. */
    private final UserRepository users;

    /** Creates new user identities with the existing account workflow. */
    private final UserService userService;

    /** Enforces permission-granting rules for access updates. */
    private final PermissionAdministration administration;

    /** Reads explicit and effective permission grants. */
    private final PermissionQueries queries;

    /** Platform and organization permission packs. */
    private final PermissionPackRepository packs;

    /** User-to-pack assignments. */
    private final UserPackAssignmentRepository assignments;

    /** Protects the final active platform super-administrator invariant. */
    private final PlatformAdminGuard administrators;

    /** Revokes sessions when an account is suspended. */
    private final EphemeralTokenService tokens;

    /**
     * Creates the platform account service.
     *
     * @param effectivePermissionService effective permission calculator
     * @param accountService existing user creation workflow
     * @param permissionAdministration access mutation rules
     * @param permissionQueries explicit and effective permission reads
     * @param permissionStore account and pack repositories
     * @param platformAdminGuard platform administrator invariant
     * @param tokenService session revocation service
     */
    public PlatformAccountService(EffectivePermissionService effectivePermissionService,
                                  UserService accountService,
                                  PermissionAdministration permissionAdministration,
                                  PermissionQueries permissionQueries, PermissionStore permissionStore,
                                  PlatformAdminGuard platformAdminGuard, EphemeralTokenService tokenService) {
        this.permissionCalculator = effectivePermissionService;
        this.users = permissionStore.users();
        this.userService = accountService;
        this.administration = permissionAdministration;
        this.queries = permissionQueries;
        this.packs = permissionStore.packs();
        this.assignments = permissionStore.assignments();
        this.administrators = platformAdminGuard;
        this.tokens = tokenService;
    }

    /** Lists platform accounts, including suspended accounts.
     * @param actorId authenticated platform operator
     * @param page zero-based page index
     * @param size page size
     * @return page of safe account records
     */
    @Transactional(readOnly = true)
    public PlatformAccountPageResponse list(UUID actorId, int page, int size) {
        return list(actorId, null, page, size);
    }

    /** Lists platform accounts, optionally narrowed by a case-insensitive name or e-mail search.
     * @param actorId authenticated platform operator
     * @param query search term, or null for all platform accounts
     * @param page zero-based page index
     * @param size page size
     * @return page of safe account records
     */
    @Transactional(readOnly = true)
    public PlatformAccountPageResponse list(UUID actorId, String query, int page, int size) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_READ);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE || (long) page * size > Integer.MAX_VALUE) {
            throw ApiException.validation("Page must be non-negative and page size must be between 1 and 100.");
        }
        String normalizedQuery = query == null ? "" : query.trim();
        String term = normalizedQuery.isEmpty() ? null : normalizedQuery;
        if (term != null && term.length() > MAX_SEARCH_TERM_LENGTH) {
            throw ApiException.validation("Search term must be at most 100 characters.");
        }
        Page<User> result = users.searchPlatformDirectory(term, PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("email"))));
        return new PlatformAccountPageResponse(result.getContent().stream()
                .map(PlatformAccountResponse::from).toList(), result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /** Creates a platform admin without a pack and returns a generated temporary password once.
     * @param actorId authenticated platform operator
     * @param request account names and email
     * @return new id and one-time temporary password
     */
    @Transactional
    public PlatformAccountCreateResponse create(UUID actorId, PlatformAccountCreateRequest request) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        String temporaryPassword = temporaryPassword();
        String email = request.email().trim().toLowerCase(java.util.Locale.ROOT);
        UUID id = userService.create(actorId, request.firstNames(), request.lastNames(), email,
                temporaryPassword, null);
        return new PlatformAccountCreateResponse(id, email,
                temporaryPassword, true);
    }

    /** Suspends a platform account and revokes its sessions after commit.
     * @param actorId authenticated platform operator
     * @param targetId platform account to suspend
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void suspend(UUID actorId, UUID targetId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        List<User> locked = users.lockPlatformAccounts();
        User target = locked.stream().filter(user -> user.getId().equals(targetId))
                .findFirst().orElseThrow(ApiException::routeNotFound);
        if (target.getAccountStatus() != AccountStatus.ACTIVE) {
            throw ApiException.conflict("Only an active platform account can be suspended.");
        }
        Runnable suspension = target::suspend;
        if (holdsSuperAdminPack(targetId)) {
            administrators.run(suspension);
        } else {
            suspension.run();
        }
        users.save(target);
        deleteSessionsAfterCommit(targetId);
    }

    /** Reactivates a suspended platform account without restoring old sessions.
     * @param actorId authenticated platform operator
     * @param targetId platform account to reactivate
     */
    @Transactional
    public void reactivate(UUID actorId, UUID targetId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        User target = users.findByOrganizationIdAndIdAndDeletedAtIsNull(null, targetId)
                .orElseThrow(ApiException::routeNotFound);
        if (target.getAccountStatus() != AccountStatus.SUSPENDED) {
            throw ApiException.conflict("Only a suspended platform account can be reactivated.");
        }
        target.reactivate();
        users.save(target);
    }

    /**
     * Reads packs, direct grants and denials for a platform account.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to inspect
     * @return explicit pack assignments, grants and denials
     */
    @Transactional(readOnly = true)
    public PermissionQueries.AccessView access(UUID actorId, UUID targetId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_READ);
        return queries.access(actorId, targetId);
    }

    /**
     * Reads effective permissions for a platform account.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to inspect
     * @return calculated effective permissions
     */
    @Transactional(readOnly = true)
    public EffectivePermissionService.Snapshot effective(UUID actorId, UUID targetId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_READ);
        return queries.effective(actorId, targetId);
    }

    /**
     * Assigns a platform-scope factory pack.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to update
     * @param packId platform pack to assign
     */
    @Transactional
    public void assignPack(UUID actorId, UUID targetId, UUID packId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_WRITE);
        administration.assignPack(actorId, targetId, packId);
    }

    /**
     * Removes a platform-scope factory pack.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to update
     * @param packId platform pack to remove
     */
    @Transactional
    public void unassignPack(UUID actorId, UUID targetId, UUID packId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_WRITE);
        administration.unassignPack(actorId, targetId, packId);
    }

    /**
     * Adds or denies one platform permission.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to update
     * @param code permission code
     * @param effect whether to allow or deny the permission
     */
    @Transactional
    public void grant(UUID actorId, UUID targetId, String code, UserPermissionGrant.Effect effect) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_WRITE);
        if (effect == UserPermissionGrant.Effect.ALLOW) {
            administration.addPermission(actorId, targetId, code);
        } else {
            administration.denyPermission(actorId, targetId, code);
        }
    }

    /**
     * Clears a direct platform permission grant or denial.
     *
     * @param actorId authenticated platform operator
     * @param targetId platform account to update
     * @param code permission code
     */
    @Transactional
    public void clear(UUID actorId, UUID targetId, String code) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCESS_WRITE);
        administration.clearPermission(actorId, targetId, code);
    }

    private void requirePlatformPermission(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissionCalculator.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() != null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
    }

    private boolean holdsSuperAdminPack(UUID userId) {
        PermissionPack pack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN")
                .orElse(null);
        return pack != null && assignments.existsById(new UserPackAssignment.Key(userId, pack.getId()));
    }

    private static String temporaryPassword() {
        byte[] random = new byte[TEMPORARY_PASSWORD_BYTES];
        RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private void deleteSessionsAfterCommit(UUID userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            tokens.deleteSession(userId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                tokens.deleteSession(userId);
            }
        });
    }
}
