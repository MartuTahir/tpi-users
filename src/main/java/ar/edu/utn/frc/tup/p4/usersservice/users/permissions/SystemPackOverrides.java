package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationPackOverride;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lets an organization change what a factory pack gives its own holders. The system pack row stays shared and
 * factory-owned; the change is stored as an override of that one organization, so no other organization is
 * affected and the override survives the startup alignment of the factory packs.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Service
public class SystemPackOverrides {

    /** Factory packs an organization may customize. ORG_ADMIN is the last-administrator marker. */
    private static final Set<String> EDITABLE_KEYS = Set.of(
            FactoryPack.STUDENT.name(), FactoryPack.PROFESSOR.name(), FactoryPack.GESTOR.name(),
            FactoryPack.ADMIN.name(), FactoryPack.ORG_ADMIN.name());

    /** Factory packs through which an organization administers itself. */
    private static final Set<String> ADMINISTRATOR_KEYS = Set.of(
            FactoryPack.ADMIN.name(), FactoryPack.ORG_ADMIN.name());

    /** What an administrator pack must keep so the organization can still manage packs and access. */
    private static final Set<String> GOVERNANCE = Set.of(UsersPermissions.PACK_READ, UsersPermissions.PACK_WRITE,
            UsersPermissions.ACCESS_READ, UsersPermissions.ACCESS_WRITE);

    /** Accounts, packs, assignments, grants and overrides. */
    private final PermissionStore store;

    /** What the actor may do. */
    private final EffectivePermissionService effective;

    /** Version of each holder. */
    private final AccessVersionService versions;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /** The current instant. */
    private final Clock clock;

    /** Audit and change notification. */
    private final ApplicationEventPublisher events;

    /**
     * Creates the service.
     *
     * @param permissionStore accounts, packs, assignments, grants and overrides
     * @param effectiveService what the actor may do
     * @param versionService version of each holder
     * @param permissionCatalog the closed list of permissions
     * @param timeSource the current instant
     * @param eventPublisher audit and change notification
     */
    public SystemPackOverrides(PermissionStore permissionStore, EffectivePermissionService effectiveService,
                               AccessVersionService versionService, PermissionCatalog permissionCatalog,
                               Clock timeSource, ApplicationEventPublisher eventPublisher) {
        this.store = permissionStore;
        this.effective = effectiveService;
        this.versions = versionService;
        this.catalog = permissionCatalog;
        this.clock = timeSource;
        this.events = eventPublisher;
    }

    /**
     * Tells whether a pack is a factory pack an organization may customize.
     *
     * @param packId the pack
     * @return {@code true} for a live system pack of organization accounts with an editable key
     */
    @Transactional(readOnly = true)
    public boolean isEditable(UUID packId) {
        return store.packs().findByIdAndDeletedAtIsNull(packId).filter(SystemPackOverrides::editable).isPresent();
    }

    /**
     * Sets the permissions a factory pack gives the actor's organization. Giving back the factory permissions
     * removes the override.
     *
     * @param actorId who edits it
     * @param packId the factory pack
     * @param codes the permissions the organization wants the pack to give
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void replace(UUID actorId, UUID packId, Set<String> codes) {
        EffectivePermissionService.Snapshot actor = actor(actorId);
        PermissionPack pack = lockedPack(packId);
        ScopeRules.requireAllowed(catalog, AccountKind.ORGANIZATION, codes);
        requireGovernanceKept(pack, codes);
        Set<String> current = store.permissionsOf(pack, actor.organizationId());
        Set<String> added = new HashSet<>(codes);
        added.removeAll(current);
        // Giving back what the factory pack grants restores the platform's own design, not an escalation.
        added.removeAll(pack.getPermissions());
        EscalationGuard.requireHeld(actor.permissions(), added);
        if (codes.equals(pack.getPermissions())) {
            reset(actor, pack, actorId, "system pack permissions reset to factory");
            return;
        }
        store.overrides().findByOrganizationIdAndPackId(actor.organizationId(), packId).ifPresentOrElse(
                override -> override.replacePermissions(codes, actorId, clock.instant()),
                () -> store.overrides().save(OrganizationPackOverride.of(actor.organizationId(), packId, codes,
                        actorId, clock.instant())));
        changed(actor, pack, actorId, "system pack permissions overridden");
    }

    /**
     * Drops the override of the actor's organization, so the factory pack applies again. Every permission this
     * gives back is one the factory pack grants, so the actor need not hold them: otherwise an administrator who
     * removed a permission outside their own pack could never restore it.
     *
     * @param actorId who resets it
     * @param packId the factory pack
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reset(UUID actorId, UUID packId) {
        EffectivePermissionService.Snapshot actor = actor(actorId);
        PermissionPack pack = lockedPack(packId);
        reset(actor, pack, actorId, "system pack permissions reset to factory");
    }

    private void reset(EffectivePermissionService.Snapshot actor, PermissionPack pack, UUID actorId,
                       String operation) {
        var override = store.overrides().findByOrganizationIdAndPackId(actor.organizationId(), pack.getId());
        if (override.isEmpty()) {
            return;
        }
        store.overrides().delete(override.get());
        changed(actor, pack, actorId, operation);
    }

    private void changed(EffectivePermissionService.Snapshot actor, PermissionPack pack, UUID actorId,
                         String operation) {
        List<UUID> holders = store.assignments().findUserIdsByPackId(pack.getId());
        List<UUID> ofOrganization = store.users().findAllById(holders).stream()
                .filter(user -> actor.organizationId().equals(user.getOrganizationId())).map(User::getId).toList();
        versions.advance(ofOrganization);
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, pack.getId(), actor.organizationId(),
                actorId, operation, pack.getKey()));
    }

    private void requireGovernanceKept(PermissionPack pack, Set<String> codes) {
        if (!ADMINISTRATOR_KEYS.contains(pack.getKey())) {
            return;
        }
        Set<String> missing = new HashSet<>(GOVERNANCE);
        missing.removeAll(codes);
        if (!missing.isEmpty()) {
            throw new PermissionRuleException(Rule.LAST_ORG_ADMIN, missing,
                    "the administrator pack must keep the permissions that manage packs and access");
        }
    }

    private PermissionPack lockedPack(UUID packId) {
        return store.packs().findByIdForUpdate(packId).filter(SystemPackOverrides::editable)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
    }

    private EffectivePermissionService.Snapshot actor(UUID actorId) {
        EffectivePermissionService.Snapshot actor = effective.snapshot(actorId)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
        if (actor.organizationId() == null || !actor.permissions().contains(UsersPermissions.PACK_WRITE)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(UsersPermissions.PACK_WRITE),
                    "the actor lacks " + UsersPermissions.PACK_WRITE);
        }
        return actor;
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private static boolean editable(PermissionPack pack) {
        return pack.getKind() == PermissionPack.Kind.SYSTEM && pack.getOrganizationId() == null
                && pack.getHolderKind() == AccountKind.ORGANIZATION && EDITABLE_KEYS.contains(pack.getKey());
    }
}
