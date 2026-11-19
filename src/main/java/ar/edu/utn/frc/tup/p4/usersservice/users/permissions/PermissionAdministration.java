package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Packs, assignments, added permissions and denials, with every rule of the
 * model: scope against the catalogue, nobody grants what they lack, an
 * organization keeps an administrator, and a resource of another organization
 * is answered as missing. Each effective change advances the version and
 * publishes {@link AccessChanged} in the same transaction.
 */
@Service
// Several collaborators are needed; the rules are the point of this class.
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveImports", "PMD.CouplingBetweenObjects", "PMD.GodClass"})
public class PermissionAdministration {

    /** Factory role packs that an organization access manager may assign. */
    private static final Set<String> ORGANIZATION_ROLE_PACK_KEYS = Set.of(
            FactoryPack.STUDENT.name(), FactoryPack.PROFESSOR.name(), FactoryPack.GESTOR.name(),
            FactoryPack.ADMIN.name());

    /** Start of a generated pack key. */
    private static final String KEY_PREFIX = "PACK_";

    /** Unique index that keeps a pack name free inside its scope. */
    private static final String NAME_INDEX = "uq_permission_packs_active_name";

    /** Accounts. */
    private final UserRepository users;

    /** Packs. */
    private final PermissionPackRepository packs;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Added and denied permissions. */
    private final UserPermissionGrantRepository grants;

    /** The calculation of what an account may do. */
    private final EffectivePermissionService effective;

    /** Versions. */
    private final AccessVersionService versions;

    /** Administrator rule. */
    private final AdministratorGuard administrators;

    /** Platform administrator invariant. */
    @Autowired
    private PlatformAdminGuard platformAdministrators;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /** Source of the change instant. */
    private final Clock clock;

    /** Publishes the change inside the transaction. */
    private final ApplicationEventPublisher events;

    /**
     * Creates the service.
     *
     * @param store accounts, packs, assignments and grants
     * @param effectiveService the calculation of what an account may do
     * @param versionService versions
     * @param administratorGuard administrator rule
     * @param permissionCatalog the closed list of permissions
     * @param timeSource source of the change instant
     * @param eventPublisher publishes the change inside the transaction
     */
    public PermissionAdministration(PermissionStore store, EffectivePermissionService effectiveService,
                                    AccessVersionService versionService, AdministratorGuard administratorGuard,
                                    PermissionCatalog permissionCatalog, Clock timeSource,
                                    ApplicationEventPublisher eventPublisher) {
        this.users = store.users();
        this.packs = store.packs();
        this.assignments = store.assignments();
        this.grants = store.grants();
        this.effective = effectiveService;
        this.versions = versionService;
        this.administrators = administratorGuard;
        this.catalog = permissionCatalog;
        this.clock = timeSource;
        this.events = eventPublisher;
    }

    /**
     * Builds a pack of the actor's organization.
     *
     * @param actorId who builds it
     * @param name display name, unique inside the organization
     * @param description description, or null
     * @param codes the permissions it holds
     * @return the new pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack createPack(UUID actorId, String name, String description, Set<String> codes) {
        Actor actor = organizationActor(actorId, UsersPermissions.PACK_WRITE);
        return newPack(actor, name, description, codes, null);
    }

    /**
     * Creates a custom platform pack after checking scope and the actor's own grants.
     *
     * @param actorId who creates the pack
     * @param name display name, unique among the shared packs
     * @param description description, or null
     * @param codes platform permissions held by the pack
     * @return the created pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack createPlatformPack(UUID actorId, String name, String description, Set<String> codes) {
        Actor actor = platformActor(actorId, UsersPermissions.PLATFORM_PACK_WRITE);
        requireFreePlatformName(name, null);
        ScopeRules.requireAllowed(catalog, AccountKind.PLATFORM, codes);
        EscalationGuard.requireHeld(actor.permissions(), codes);
        PermissionPack pack = PermissionPack.customPlatform(generatedKey(), name, codes, actor.id(), clock.instant());
        pack.describe(name, description, clock.instant());
        return saveNamed(pack);
    }

    /**
     * Updates the name and description of a custom platform pack.
     *
     * @param actorId who updates the pack
     * @param packId the pack
     * @param name display name
     * @param description description, or null
     * @return the updated pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack updatePlatformPack(UUID actorId, UUID packId, String name, String description) {
        platformActor(actorId, UsersPermissions.PLATFORM_PACK_WRITE);
        PermissionPack pack = ownPlatformCustomPack(packId, true);
        requireFreePlatformName(name, packId);
        pack.describe(name, description, clock.instant());
        PermissionPack saved = saveNamed(pack);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, packId, null, actorId,
                "platform pack updated", pack.getKey()));
        return saved;
    }

    /**
     * Replaces the permissions of a custom platform pack.
     *
     * @param actorId who updates the pack
     * @param packId the pack
     * @param codes replacement platform permissions
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void replacePlatformPackPermissions(UUID actorId, UUID packId, Set<String> codes) {
        Actor actor = platformActor(actorId, UsersPermissions.PLATFORM_PACK_WRITE);
        PermissionPack pack = ownPlatformCustomPack(packId, true);
        ScopeRules.requireAllowed(catalog, AccountKind.PLATFORM, codes);
        Set<String> added = new HashSet<>(codes);
        added.removeAll(pack.getPermissions());
        EscalationGuard.requireHeld(actor.permissions(), added);
        pack.replacePermissions(codes, clock.instant());
        packs.save(pack);
        List<UUID> holders = assignments.findUserIdsByPackId(packId);
        versions.advance(holders);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, packId, null, actorId,
                "platform pack permissions replaced", pack.getKey()));
    }

    /**
     * Soft-deletes a custom platform pack that no account holds.
     *
     * @param actorId who deletes the pack
     * @param packId the pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deletePlatformPack(UUID actorId, UUID packId) {
        platformActor(actorId, UsersPermissions.PLATFORM_PACK_WRITE);
        PermissionPack pack = ownPlatformCustomPack(packId, true);
        if (assignments.countByPackId(packId) > 0) {
            throw new PermissionRuleException(Rule.CONFLICT, Set.of(), "the pack is still assigned");
        }
        pack.delete(clock.instant());
        packs.save(pack);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, packId, null, actorId,
                "platform pack deleted", pack.getKey()));
    }

    /**
     * Sets or clears the default role for an organization pack.
     *
     * @param actorId who changes the default
     * @param packId the custom pack
     * @param role organization role, or null to clear
     * @return the updated pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack selectOrganizationPackDefault(UUID actorId, UUID packId, String role) {
        Actor actor = organizationActor(actorId, UsersPermissions.PACK_WRITE);
        PermissionPack pack = ownCustomPack(packId, actor.organizationId(), true);
        validateDefaultRole(AccountKind.ORGANIZATION, role);
        return changeDefault(actor, pack, role);
    }

    /**
     * Sets or clears the default role for a platform pack.
     *
     * @param actorId who changes the default
     * @param packId the custom pack
     * @param role platform role, or null to clear
     * @return the updated pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack selectPlatformPackDefault(UUID actorId, UUID packId, String role) {
        Actor actor = platformActor(actorId, UsersPermissions.PLATFORM_PACK_WRITE);
        PermissionPack pack = ownPlatformCustomPack(packId, true);
        validateDefaultRole(AccountKind.PLATFORM, role);
        return changeDefault(actor, pack, role);
    }

    private PermissionPack changeDefault(Actor actor, PermissionPack selected, String role) {
        if (Objects.equals(selected.getDefaultForRole(), role)) {
            return selected;
        }
        Instant now = clock.instant();
        String previousRole = selected.getDefaultForRole();
        if (previousRole != null) {
            selected.setDefaultForRole(null, now);
            packs.saveAndFlush(selected);
        }
        if (role != null) {
            packs.findDefaultForRoleForUpdate(selected.getOrganizationId(), selected.getHolderKind(), role)
                    .filter(current -> !current.getId().equals(selected.getId()))
                    .ifPresent(current -> {
                        current.setDefaultForRole(null, now);
                        packs.saveAndFlush(current);
                    });
            selected.setDefaultForRole(role, now);
        }
        PermissionPack saved = packs.save(selected);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, selected.getId(),
                actor.organizationId(), actor.id(), "pack default changed", role == null ? previousRole : role));
        return saved;
    }

    private static void validateDefaultRole(AccountKind kind, String role) {
        if (role == null) {
            return;
        }
        boolean valid = kind == AccountKind.PLATFORM
                ? Set.of("PLATFORM_SUPER_ADMIN", "PLATFORM_VIEWER").contains(role)
                : Set.of("ADMIN", "GESTOR", "PROFESSOR", "STUDENT").contains(role);
        if (!valid) {
            throw ApiException.validation("default_for_role is not valid for this account scope.");
        }
    }

    /**
     * Copies a pack the actor can see into a new pack of their organization.
     * The copy is custom: it never counts as the administrator pack.
     *
     * @param actorId who copies it
     * @param sourcePackId the pack to copy
     * @param name name of the copy, unique inside the organization
     * @return the new pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PermissionPack copyPack(UUID actorId, UUID sourcePackId, String name) {
        Actor actor = organizationActor(actorId, UsersPermissions.PACK_WRITE);
        PermissionPack source = visiblePack(sourcePackId, actor.organizationId());
        if (source.getHolderKind() != AccountKind.ORGANIZATION) {
            throw notFound();
        }
        return newPack(actor, name, source.getDescription(), source.getPermissions(), source.getId());
    }

    /**
     * Replaces the permissions of a custom pack of the actor's organization.
     *
     * @param actorId who edits it
     * @param packId the pack
     * @param codes the new permissions
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void replacePackPermissions(UUID actorId, UUID packId, Set<String> codes) {
        Actor actor = organizationActor(actorId, UsersPermissions.PACK_WRITE);
        PermissionPack pack = ownCustomPack(packId, actor.organizationId(), true);
        ScopeRules.requireAllowed(catalog, AccountKind.ORGANIZATION, codes);
        Set<String> added = new HashSet<>(codes);
        added.removeAll(pack.getPermissions());
        EscalationGuard.requireHeld(actor.permissions(), added);
        pack.replacePermissions(codes, clock.instant());
        packs.save(pack);
        List<UUID> holders = assignments.findUserIdsByPackId(packId);
        versions.advance(holders);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, packId, actor.organizationId(),
                actorId, "pack permissions replaced", pack.getKey()));
    }

    /**
     * Deletes a custom pack nobody holds.
     *
     * @param actorId who deletes it
     * @param packId the pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deletePack(UUID actorId, UUID packId) {
        Actor actor = organizationActor(actorId, UsersPermissions.PACK_WRITE);
        PermissionPack pack = ownCustomPack(packId, actor.organizationId(), true);
        if (assignments.countByPackId(packId) > 0) {
            throw new PermissionRuleException(Rule.CONFLICT, Set.of(), "the pack is still assigned");
        }
        pack.delete(clock.instant());
        packs.save(pack);
    }

    /**
     * Gives a pack to an account.
     *
     * @param actorId who assigns it
     * @param targetId the account that receives it
     * @param packId the pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void assignPack(UUID actorId, UUID targetId, UUID packId) {
        Actor actor = actor(actorId);
        User target = target(actor, targetId);
        requireAccessRight(actor, target);
        PermissionPack pack = visiblePack(packId, target.getOrganizationId());
        if (pack.getHolderKind() != kindOf(target)) {
            throw new PermissionRuleException(Rule.WRONG_SCOPE, Set.of(), "the pack is not for this kind of account");
        }
        if (assignments.existsById(new UserPackAssignment.Key(targetId, packId))) {
            return;
        }
        // Base role packs are explicit access assignments; the administrator pack, custom packs and direct grants
        // remain bounded by what the actor holds.
        if (!isOrganizationRolePack(pack) || FactoryPack.ADMIN.name().equals(pack.getKey())) {
            AccessGrants before = effective.grantsOf(targetId);
            List<Set<String>> packSets = new ArrayList<>(before.packs());
            packSets.add(pack.getPermissions());
            EscalationGuard.requireNoEscalation(actor.permissions(), before,
                    new AccessGrants(packSets, before.extras(), before.denials()));
        }
        assignments.save(UserPackAssignment.of(targetId, packId, actorId, clock.instant()));
        changed(target, actorId, "pack assigned", pack.getKey());
    }

    private static boolean isOrganizationRolePack(PermissionPack pack) {
        return pack.getKind() == PermissionPack.Kind.SYSTEM
                && pack.getOrganizationId() == null
                && pack.getHolderKind() == AccountKind.ORGANIZATION
                && ORGANIZATION_ROLE_PACK_KEYS.contains(pack.getKey());
    }

    /**
     * Takes a pack away from an account. Taking the system administrator pack
     * from the last administrator is rejected.
     *
     * @param actorId who removes it
     * @param targetId the account
     * @param packId the pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void unassignPack(UUID actorId, UUID targetId, UUID packId) {
        Actor actor = actor(actorId);
        User target = target(actor, targetId);
        requireAccessRight(actor, target);
        PermissionPack pack = visiblePack(packId, target.getOrganizationId());
        UserPackAssignment.Key key = new UserPackAssignment.Key(targetId, packId);
        if (!assignments.existsById(key)) {
            throw notFound();
        }
        Runnable remove = () -> assignments.deleteById(key);
        if (administrators.isOrgAdminPack(pack) && target.getOrganizationId() != null) {
            administrators.run(target.getOrganizationId(), remove);
        } else if (platformAdministrators.isSuperAdminPack(pack) && target.getOrganizationId() == null) {
            platformAdministrators.run(remove);
        } else {
            remove.run();
        }
        changed(target, actorId, "pack removed", pack.getKey());
    }

    /**
     * Adds a permission to one account.
     *
     * @param actorId who adds it
     * @param targetId the account
     * @param code the permission
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void addPermission(UUID actorId, UUID targetId, String code) {
        setGrant(actorId, targetId, code, UserPermissionGrant.Effect.ALLOW);
    }

    /**
     * Denies a permission to one account whatever else gives it.
     *
     * @param actorId who denies it
     * @param targetId the account
     * @param code the permission
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void denyPermission(UUID actorId, UUID targetId, String code) {
        setGrant(actorId, targetId, code, UserPermissionGrant.Effect.DENY);
    }

    /**
     * Removes the added or denied mark of a permission on one account.
     * Removing a denial re-enables access supplied by another source, so it counts as an elevation unless
     * the actor is taking back a restriction they set on themselves.
     *
     * @param actorId who removes it
     * @param targetId the account
     * @param code the permission
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void clearPermission(UUID actorId, UUID targetId, String code) {
        Actor actor = actor(actorId);
        User target = target(actor, targetId);
        UserPermissionGrant grant = grants.findByUserIdAndPermissionCode(targetId, code)
                .orElseThrow(PermissionAdministration::notFound);
        // Taking back a restriction one set on oneself never needs the access right, which the restriction may remove.
        boolean ownDenial = actorId.equals(targetId) && grant.getEffect() == UserPermissionGrant.Effect.DENY
                && actorId.equals(grant.getCreatedByUserId());
        if (!ownDenial) {
            requireAccessRight(actor, target);
        }
        AccessGrants before = effective.grantsOf(targetId);
        Set<String> extras = new HashSet<>(before.extras());
        Set<String> denials = new HashSet<>(before.denials());
        extras.remove(code);
        denials.remove(code);
        if (!ownDenial) {
            EscalationGuard.requireNoEscalation(actor.permissions(), before,
                    new AccessGrants(before.packs(), extras, denials));
        }
        mutate(target, () -> grants.delete(grant));
        changed(target, actorId, "permission cleared", code);
    }

    private void setGrant(UUID actorId, UUID targetId, String code, UserPermissionGrant.Effect effect) {
        Actor actor = actor(actorId);
        User target = target(actor, targetId);
        requireAccessRight(actor, target);
        ScopeRules.requireAllowed(catalog, kindOf(target), Set.of(code));
        AccessGrants before = effective.grantsOf(targetId);
        Set<String> extras = new HashSet<>(before.extras());
        Set<String> denials = new HashSet<>(before.denials());
        extras.remove(code);
        denials.remove(code);
        (effect == UserPermissionGrant.Effect.ALLOW ? extras : denials).add(code);
        EscalationGuard.requireNoEscalation(actor.permissions(), before,
                new AccessGrants(before.packs(), extras, denials));
        Runnable save = () -> grants.save(grants.findByUserIdAndPermissionCode(targetId, code)
                .map(existing -> {
                    existing.change(effect, actorId, clock.instant());
                    return existing;
                }).orElseGet(() -> UserPermissionGrant.of(targetId, code, effect, actorId, clock.instant())));
        mutate(target, save);
        changed(target, actorId, effect == UserPermissionGrant.Effect.ALLOW ? "permission added"
                : "permission denied", code);
    }

    // Runs a change that may remove an administrator under the organization lock.
    private void mutate(User target, Runnable change) {
        if (target.getOrganizationId() != null) {
            administrators.run(target.getOrganizationId(), change);
        } else {
            platformAdministrators.run(change);
        }
    }

    private void changed(User target, UUID actorId, String operation, String detail) {
        versions.advance(List.of(target.getId()));
        events.publishEvent(new AccessChanged(AccessChanged.Scope.USER, target.getId(), null,
                target.getOrganizationId(), actorId, operation, detail));
    }

    private PermissionPack newPack(Actor actor, String name, String description, Set<String> codes,
                                   UUID copiedFrom) {
        UUID organizationId = actor.organizationId();
        requireFreeOrganizationName(name, organizationId);
        ScopeRules.requireAllowed(catalog, AccountKind.ORGANIZATION, codes);
        EscalationGuard.requireHeld(actor.permissions(), codes);
        PermissionPack pack = PermissionPack.custom(organizationId, generatedKey(), name, codes, actor.id(), copiedFrom,
                clock.instant());
        pack.describe(name, description, clock.instant());
        return saveNamed(pack);
    }

    private static String generatedKey() {
        return KEY_PREFIX + UUID.randomUUID().toString().replace("-", "");
    }

    // An organization also sees the system packs, so their stored and shown names are taken too.
    private void requireFreeOrganizationName(String name, UUID organizationId) {
        String wanted = name.trim();
        if (packs.existsByNameAndOrganizationIdAndDeletedAtIsNull(wanted, organizationId)
                || packs.existsByNameAndOrganizationIdIsNullAndHolderKindAndDeletedAtIsNull(wanted,
                        AccountKind.ORGANIZATION)
                || FactoryPack.isDisplayName(wanted, AccountKind.ORGANIZATION)) {
            throw nameTaken();
        }
    }

    // Platform packs share the scope of the system packs, whatever kind of account holds them.
    private void requireFreePlatformName(String name, UUID renamedPackId) {
        String wanted = name.trim();
        boolean stored = renamedPackId == null
                ? packs.existsByNameAndOrganizationIdIsNullAndDeletedAtIsNull(wanted)
                : packs.existsByNameAndOrganizationIdIsNullAndIdNotAndDeletedAtIsNull(wanted, renamedPackId);
        if (stored || FactoryPack.isDisplayName(wanted, AccountKind.PLATFORM)) {
            throw nameTaken();
        }
    }

    // The check above can lose a race; the unique index settles it with the same answer, so the rule is the signal.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private PermissionPack saveNamed(PermissionPack pack) {
        try {
            return packs.saveAndFlush(pack);
        } catch (DataIntegrityViolationException e) {
            String cause = e.getMostSpecificCause().getMessage();
            if (cause != null && cause.contains(NAME_INDEX)) {
                throw nameTaken();
            }
            throw e;
        }
    }

    private static PermissionRuleException nameTaken() {
        return new PermissionRuleException(Rule.PACK_NAME_TAKEN, Set.of(), "a pack with that name already exists");
    }

    private PermissionPack visiblePack(UUID packId, UUID organizationId) {
        return packs.findByIdAndDeletedAtIsNull(packId)
                .filter(pack -> pack.getOrganizationId() == null || pack.getOrganizationId().equals(organizationId))
                .orElseThrow(PermissionAdministration::notFound);
    }

    private PermissionPack ownCustomPack(UUID packId, UUID organizationId, boolean lock) {
        Optional<PermissionPack> found = lock ? packs.findByIdForUpdate(packId) : packs.findByIdAndDeletedAtIsNull(packId);
        return found.filter(pack -> pack.getKind() == PermissionPack.Kind.CUSTOM
                && organizationId.equals(pack.getOrganizationId())).orElseThrow(PermissionAdministration::notFound);
    }

    private PermissionPack ownPlatformCustomPack(UUID packId, boolean lock) {
        Optional<PermissionPack> found = lock ? packs.findByIdForUpdate(packId) : packs.findByIdAndDeletedAtIsNull(packId);
        return found.filter(pack -> pack.getKind() == PermissionPack.Kind.CUSTOM
                && pack.getOrganizationId() == null && pack.getHolderKind() == AccountKind.PLATFORM)
                .orElseThrow(PermissionAdministration::notFound);
    }

    private Actor organizationActor(UUID actorId, String requiredPermission) {
        Actor actor = actor(actorId);
        if (actor.organizationId() == null || !actor.permissions().contains(requiredPermission)) {
            throw missing(requiredPermission);
        }
        return actor;
    }

    private Actor platformActor(UUID actorId, String requiredPermission) {
        Actor actor = actor(actorId);
        if (actor.organizationId() != null || !actor.permissions().contains(requiredPermission)) {
            throw missing(requiredPermission);
        }
        return actor;
    }

    private Actor actor(UUID actorId) {
        EffectivePermissionService.Snapshot snapshot = effective.snapshot(actorId)
                .orElseThrow(PermissionAdministration::notFound);
        return new Actor(actorId, snapshot.organizationId(), snapshot.permissions());
    }

    private User target(Actor actor, UUID targetId) {
        return users.findById(targetId)
                .filter(user -> user.getDeletedAt() == null)
                .filter(user -> Objects.equals(user.getOrganizationId(), actor.organizationId()))
                .orElseThrow(PermissionAdministration::notFound);
    }

    private void requireAccessRight(Actor actor, User target) {
        String required = target.getOrganizationId() == null ? UsersPermissions.PLATFORM_ACCESS_WRITE
                : UsersPermissions.ACCESS_WRITE;
        if (!actor.permissions().contains(required)) {
            throw missing(required);
        }
    }

    private static AccountKind kindOf(User user) {
        return user.getOrganizationId() == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION;
    }

    private static PermissionRuleException notFound() {
        return new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found");
    }

    private static PermissionRuleException missing(String permission) {
        return new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(permission),
                "the actor lacks " + permission);
    }

    // Who makes a change and what they may do.
    private record Actor(UUID id, UUID organizationId, Set<String> permissions) {
    }
}
