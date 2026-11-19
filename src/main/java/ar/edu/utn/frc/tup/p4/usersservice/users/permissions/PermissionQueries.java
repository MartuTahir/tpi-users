package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * What the administration screens read. Each read needs its own permission,
 * and a resource of another organization is answered as missing.
 */
@Service
public class PermissionQueries {

    /** Shared public response detail for absent resources. */
    private static final String RESOURCE_NOT_FOUND = "not found";

    /** Factory packs that name what a platform account is, the widest first. */
    private static final List<String> PLATFORM_ROLE_PACKS = List.of(FactoryPack.PLATFORM_SUPER_ADMIN.name(),
            FactoryPack.PLATFORM_VIEWER.name());

    /** Accounts, packs, assignments and grants. */
    private final PermissionStore store;

    /** The calculation of what an account may do. */
    private final EffectivePermissionService effectivePermissions;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /** @param userId target account id
     * @param packs assigned packs
     * @param extras extra permissions
     * @param denials denied permissions
     * @param account safe account summary
     * @param sources origins by permission code */
    public record AccessView(UUID userId, List<PermissionPack> packs, Set<String> extras, Set<String> denials,
                             AccountView account, Map<String, List<AccessSourceView>> sources) {
    }

    /** Safe identity details shown above an access review.
     * @param displayName account's first and last names
     * @param email primary email when visible to the actor
     * @param role role label
     * @param status lifecycle status
     */
    public record AccountView(String displayName, String email, String role, String status) { }

    /** A pack, role baseline, or direct grant that affects one permission.
     * @param type origin kind
     * @param packId source pack id, if applicable
     * @param packName source pack name, if applicable
     * @param effect direct grant effect, if applicable
     */
    public record AccessSourceView(String type, String packId, String packName, String effect) { }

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
        this.effectivePermissions = effectiveService;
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
     * A pack as one organization sees it.
     *
     * @param pack the pack
     * @param permissions the permissions in force
     * @param customized whether an override replaces the factory ones
     */
    public record PackView(PermissionPack pack, Set<String> permissions, boolean customized) { }

    /**
     * Shows a pack the way the actor's organization sees it.
     *
     * @param actorId who asks
     * @param pack the pack
     * @return the pack with the permissions in force for the actor's organization
     */
    @Transactional(readOnly = true)
    public PackView view(UUID actorId, PermissionPack pack) {
        UUID organizationId = snapshot(actorId).organizationId();
        Set<String> permissions = store.permissionsOf(pack, organizationId);
        return new PackView(pack, permissions, !permissions.equals(pack.getPermissions()));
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
        return store.packs().findVisibleTo(actor.organizationId(),
                actor.organizationId() == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION);
    }

    /**
     * Lists platform-only packs for an authorized platform operator.
     *
     * @param actorId authenticated platform operator
     * @return platform factory packs
     */
    @Transactional(readOnly = true)
    public List<PermissionPack> platformPacks(UUID actorId) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        if (actor.organizationId() != null
                || !actor.permissions().contains(UsersPermissions.PLATFORM_ACCESS_READ)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(UsersPermissions.PLATFORM_ACCESS_READ),
                    "cannot read platform packs");
        }
        return store.packs().findVisibleTo(null, AccountKind.PLATFORM);
    }

    /**
     * Reads a factory pack that represents a role label in the actor's scope.
     *
     * @param actorId authenticated operator
     * @param role role label to resolve
     * @return matching factory pack
     */
    @Transactional(readOnly = true)
    public PermissionPack rolePack(UUID actorId, String role) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        boolean platform = actor.organizationId() == null;
        String required = platform ? UsersPermissions.PLATFORM_ACCESS_READ : UsersPermissions.PACK_READ;
        if (!actor.permissions().contains(required)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(required), "cannot read role access");
        }
        String key;
        if (platform) {
            if (!PLATFORM_ROLE_PACKS.contains(role)) {
                throw new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND);
            }
            key = role;
        } else {
            if (!Set.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN").contains(role)) {
                throw new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND);
            }
            key = role;
        }
        return store.packs().findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(key)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND));
    }

    /**
     * Reads the effective permission snapshot of a same-scope account.
     *
     * @param actorId authenticated operator
     * @param targetId account whose effective permissions are read
     * @return calculated permission snapshot
     */
    @Transactional(readOnly = true)
    public EffectivePermissionService.Snapshot effective(UUID actorId, UUID targetId) {
        EffectivePermissionService.Snapshot actor = snapshot(actorId);
        User target = store.users().findById(targetId)
                .filter(user -> user.getDeletedAt() == null)
                .filter(user -> Objects.equals(user.getOrganizationId(), actor.organizationId()))
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND));
        String required = target.getOrganizationId() == null ? UsersPermissions.PLATFORM_ACCESS_READ
                : UsersPermissions.ACCESS_READ;
        if (!actor.permissions().contains(required)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(required), "cannot read access");
        }
        return effectivePermissions.snapshot(targetId)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND));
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
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND));
        String required = target.getOrganizationId() == null ? UsersPermissions.PLATFORM_ACCESS_READ
                : UsersPermissions.ACCESS_READ;
        if (!actor.permissions().contains(required)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(required), "cannot read access");
        }
        AccessGrants grants = effectivePermissions.grantsOf(targetId);
        List<UUID> packIds = store.assignments().findByUserId(targetId).stream()
                .map(UserPackAssignment::getPackId).toList();
        AccountKind targetKind = target.getOrganizationId() == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION;
        List<PermissionPack> assignedPacks = store.packs().findByIdInAndDeletedAtIsNull(packIds).stream()
                .filter(pack -> pack.getHolderKind() == targetKind)
                .filter(pack -> pack.getOrganizationId() == null
                        || Objects.equals(pack.getOrganizationId(), target.getOrganizationId()))
                .sorted(Comparator.comparing(PermissionPack::getKey)).toList();
        Set<String> extras = scopedCodes(grants.extras(), targetKind);
        Set<String> denials = scopedCodes(grants.denials(), targetKind);
        // A platform account has no role column: what it is comes from
        // the factory pack it holds.
        String role = target.getOrganizationId() == null ? platformRole(assignedPacks) : target.getRole().name();
        Map<String, List<AccessSourceView>> sources = accessSources(target, assignedPacks, extras, denials,
                targetKind, role);
        String displayName = java.util.stream.Stream.of(target.getFirstNames(), target.getLastNames())
                .filter(Objects::nonNull).map(String::trim).filter(value -> !value.isEmpty())
                .collect(java.util.stream.Collectors.joining(" "));
        boolean canSeeEmail = target.getOrganizationId() == null
                ? actor.permissions().contains(UsersPermissions.PLATFORM_ACCOUNT_READ)
                : actor.permissions().contains(UsersPermissions.USERS_CREATE);
        AccountView account = new AccountView(displayName, canSeeEmail ? target.getEmail() : null, role,
                target.getAccountStatus().name());
        return new AccessView(targetId, assignedPacks, extras, denials, account, sources);
    }

    /**
     * Names what a platform account is from the factory packs it holds.
     *
     * @param assignedPacks the packs the account holds
     * @return the widest platform factory pack it holds, or null when it
     *         holds none of them
     */
    private static String platformRole(List<PermissionPack> assignedPacks) {
        return PLATFORM_ROLE_PACKS.stream()
                .filter(key -> assignedPacks.stream().anyMatch(pack -> isFactoryPack(pack, key)))
                .findFirst().orElse(null);
    }

    private static boolean isFactoryPack(PermissionPack pack, String key) {
        return pack.getOrganizationId() == null && pack.getKind() == PermissionPack.Kind.SYSTEM
                && pack.getKey().equals(key);
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    private Map<String, List<AccessSourceView>> accessSources(User target, List<PermissionPack> assignedPacks,
                                                               Set<String> extras, Set<String> denials,
                                                               AccountKind targetKind, String rolePackKey) {
        Map<String, List<AccessSourceView>> sources = new TreeMap<>();
        for (PermissionPack pack : assignedPacks) {
            boolean rolePack = rolePackKey != null && isFactoryPack(pack, rolePackKey);
            String type = rolePack ? "ROLE_PACK" : "PACK";
            store.permissionsOf(pack, target.getOrganizationId()).stream().sorted().forEach(code -> addSource(sources, code,
                    new AccessSourceView(type, pack.getId().toString(), pack.getName(), null), targetKind));
        }
        extras.forEach(code -> addSource(sources, code, new AccessSourceView("DIRECT", null, null, "ALLOW"),
                targetKind));
        denials.forEach(code -> addSource(sources, code, new AccessSourceView("DIRECT", null, null, "DENY"),
                targetKind));
        sources.replaceAll((code, values) -> List.copyOf(values));
        return Collections.unmodifiableMap(sources);
    }

    private void addSource(Map<String, List<AccessSourceView>> sources, String code, AccessSourceView source,
                           AccountKind targetKind) {
        if (scopeAllowed(code, targetKind)) {
            sources.computeIfAbsent(code, ignored -> new ArrayList<>()).add(source);
        }
    }

    private Set<String> scopedCodes(Set<String> codes, AccountKind targetKind) {
        return codes.stream().filter(code -> scopeAllowed(code, targetKind))
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }

    private boolean scopeAllowed(String code, AccountKind targetKind) {
        return catalog.find(code).filter(entry -> entry.scope().equals(targetKind.scope())).isPresent();
    }

    private EffectivePermissionService.Snapshot snapshot(UUID actorId) {
        return effectivePermissions.snapshot(actorId)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), RESOURCE_NOT_FOUND));
    }
}
