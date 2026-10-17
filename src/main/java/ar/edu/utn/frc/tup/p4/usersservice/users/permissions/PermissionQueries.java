package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * What the administration screens read. Each read needs its own permission,
 * and a resource of another organization is answered as missing.
 */
@Service
public class PermissionQueries {

    /** Accounts, packs, assignments and grants. */
    private final PermissionStore store;

    /** The calculation of what an account may do. */
    private final EffectivePermissionService effective;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /**
     * What an account was given.
     *
     * @param userId the account
     * @param packs the packs it holds
     * @param extras permissions added to it
     * @param denials permissions denied to it
     */
    public record AccessView(UUID userId, List<PermissionPack> packs, Set<String> extras, Set<String> denials) {
    }

    /**
     * Creates the service.
     *
     * @param permissionStore accounts, packs, assignments and grants
     * @param effectiveService the calculation of what an account may do
     * @param permissionCatalog the closed list of permissions
     */
    public PermissionQueries(PermissionStore permissionStore, EffectivePermissionService effectiveService,
                             PermissionCatalog permissionCatalog) {
        this.store = permissionStore;
        this.effective = effectiveService;
        this.catalog = permissionCatalog;
    }

    /**
     * Lists the permissions an organization (or the platform) can put in a pack.
     *
     * @param actorId who asks
     * @return the catalogue entries of the scope the actor administers
     */
    @Transactional(readOnly = true)
    public List<PermissionCatalog.Entry> catalogue(UUID actorId) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        boolean allowed = actor.permissions().contains(UsersPermissions.PACK_READ)
                || actor.permissions().contains(UsersPermissions.ACCESS_READ)
                || actor.permissions().contains(UsersPermissions.PLATFORM_ACCESS_READ);
        if (!allowed) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(), "cannot read the catalogue");
        }
        String scope = (actor.organizationId() == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION).scope();
        return catalog.entries().stream().filter(entry -> entry.scope().equals(scope)).toList();
    }

    /**
     * Lists the packs the actor's organization can use.
     *
     * @param actorId who asks
     * @return system packs and the organization's own
     */
    @Transactional(readOnly = true)
    public List<PermissionPack> packs(UUID actorId) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        if (!actor.permissions().contains(UsersPermissions.PACK_READ)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(UsersPermissions.PACK_READ),
                    "cannot read packs");
        }
        return store.packs().findVisibleTo(actor.organizationId());
    }

    /**
     * Reads what an account was given.
     *
     * @param actorId who asks
     * @param targetId the account
     * @return its packs, added permissions and denials
     */
    @Transactional(readOnly = true)
    public AccessView access(UUID actorId, UUID targetId) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        User target = store.users().findById(targetId)
                .filter(user -> user.getDeletedAt() == null)
                .filter(user -> Objects.equals(user.getOrganizationId(), actor.organizationId()))
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
        String required = target.getOrganizationId() == null ? UsersPermissions.PLATFORM_ACCESS_READ
                : UsersPermissions.ACCESS_READ;
        if (!actor.permissions().contains(required)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(required), "cannot read access");
        }
        AccessGrants grants = effective.grantsOf(targetId);
        List<UUID> packIds = store.assignments().findByUserId(targetId).stream()
                .map(UserPackAssignment::getPackId).toList();
        return new AccessView(targetId, store.packs().findByIdInAndDeletedAtIsNull(packIds),
                new TreeSet<>(grants.extras()), new TreeSet<>(grants.denials()));
    }

    private EffectivePermissionService.Snapshot snapshot(UUID actorId) {
        return effective.snapshot(actorId)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
    }
}
