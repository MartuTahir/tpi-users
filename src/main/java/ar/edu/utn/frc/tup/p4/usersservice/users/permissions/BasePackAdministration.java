package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionCatalogSeenCodeRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Lets a platform administrator add and remove permissions on the base packs, the system packs every
 * organization starts from. The change reaches every holder that has no organization override of that pack, is
 * recorded in the permission audit, and marks the pair as seen so the startup reconciliation never undoes it.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Service
public class BasePackAdministration {

    /** Audit operation of a code a platform administrator added to a base pack. */
    public static final String ADDED = "base pack permission added";

    /** Audit operation of a code a platform administrator removed from a base pack. */
    public static final String REMOVED = "base pack permission removed";

    /** Operations the base pack history shows. */
    private static final List<String> HISTORY_ACTIONS = List.of(ADDED, REMOVED, FactoryPackSeeder.SEEDED);

    /** Most history entries one read returns. */
    private static final int MAX_HISTORY = 200;

    /** What the administrator packs keep so every organization can still manage packs and access. */
    private static final Set<String> ORGANIZATION_GOVERNANCE = Set.of(UsersPermissions.PACK_READ,
            UsersPermissions.PACK_WRITE, UsersPermissions.ACCESS_READ, UsersPermissions.ACCESS_WRITE);

    /** Accounts, packs and assignments. */
    private final PermissionStore store;

    /** What the actor may do. */
    private final EffectivePermissionService effective;

    /** Version of each holder. */
    private final AccessVersionService versions;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /** Pairs the startup reconciliation must not add again. */
    private final PermissionCatalogSeenCodeRepository seen;

    /** The permission audit. */
    private final PermissionAuditRepository audit;

    /** The current instant. */
    private final Clock clock;

    /** Audit and change notification. */
    private final ApplicationEventPublisher events;

    /**
     * One line of the base pack history.
     *
     * @param id audit entry
     * @param packKey the base pack
     * @param code the permission
     * @param operation added, removed or seeded
     * @param actorId who did it, null for the startup reconciliation
     * @param actorName display name of the actor, null when unknown
     * @param at when
     */
    public record HistoryEntry(UUID id, String packKey, String code, String operation, UUID actorId,
                               String actorName, Instant at) {
    }

    /**
     * Creates the service.
     *
     * @param permissionStore accounts, packs and assignments
     * @param effectiveService what the actor may do
     * @param versionService version of each holder
     * @param permissionCatalog the closed list of permissions
     * @param seenRepository pairs the startup reconciliation must not add again
     * @param auditRepository the permission audit
     * @param timeSource the current instant
     * @param eventPublisher audit and change notification
     */
    // The service needs each of these collaborators; grouping them would only hide the dependencies.
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public BasePackAdministration(PermissionStore permissionStore, EffectivePermissionService effectiveService,
                                  AccessVersionService versionService, PermissionCatalog permissionCatalog,
                                  PermissionCatalogSeenCodeRepository seenRepository,
                                  PermissionAuditRepository auditRepository, Clock timeSource,
                                  ApplicationEventPublisher eventPublisher) {
        this.store = permissionStore;
        this.effective = effectiveService;
        this.versions = versionService;
        this.catalog = permissionCatalog;
        this.seen = seenRepository;
        this.audit = auditRepository;
        this.clock = timeSource;
        this.events = eventPublisher;
    }

    /**
     * Lists the base packs with their permissions.
     *
     * @param actorId who reads them
     * @return the live base packs, in the order {@link FactoryPack} declares them
     */
    @Transactional(readOnly = true)
    public List<PermissionPack> packs(UUID actorId) {
        platformActor(actorId, UsersPermissions.PLATFORM_ACCESS_READ);
        List<PermissionPack> packs = new ArrayList<>();
        for (FactoryPack definition : FactoryPack.values()) {
            store.packs().findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(definition.name()).ifPresent(packs::add);
        }
        return packs;
    }

    /**
     * Lists the whole catalogue a base pack may draw from.
     *
     * @param actorId who reads it
     * @return every declared permission, sorted by code
     */
    @Transactional(readOnly = true)
    public List<PermissionCatalog.Entry> catalogue(UUID actorId) {
        platformActor(actorId, UsersPermissions.PLATFORM_ACCESS_READ);
        return catalog.entries();
    }

    /**
     * Adds a permission to a base pack; {@code ADMIN} and {@code ORG_ADMIN} change together. Adding one the pack
     * already has changes nothing.
     *
     * @param actorId who adds it
     * @param packKey the base pack
     * @param code the permission
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    // Each iteration needs its own object: it is the per-target working copy.
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    public void add(UUID actorId, String packKey, String code) {
        platformActor(actorId, UsersPermissions.PLATFORM_BASE_PACKS_WRITE);
        FactoryPack definition = BasePacks.byKey(packKey);
        ScopeRules.requireAllowed(catalog, definition.kind(), Set.of(code));
        for (FactoryPack target : BasePacks.linked(definition)) {
            PermissionPack pack = locked(target);
            markSeen(target, code);
            if (pack.getPermissions().contains(code)) {
                continue;
            }
            Set<String> permissions = new HashSet<>(pack.getPermissions());
            permissions.add(code);
            changed(pack, permissions, actorId, ADDED, code);
        }
    }

    /**
     * Removes a permission from a base pack; {@code ADMIN} and {@code ORG_ADMIN} change together. Removing one the
     * pack does not have changes nothing.
     *
     * @param actorId who removes it
     * @param packKey the base pack
     * @param code the permission
     * @throws PermissionRuleException with {@code LAST_PLATFORM_ADMIN} when the platform pack would lose
     *     {@code platform.base-packs.write}, or {@code LAST_ORG_ADMIN} when an administrator pack would lose what
     *     manages packs and access
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    // Each iteration needs its own object: it is the per-target working copy.
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    public void remove(UUID actorId, String packKey, String code) {
        platformActor(actorId, UsersPermissions.PLATFORM_BASE_PACKS_WRITE);
        FactoryPack definition = BasePacks.byKey(packKey);
        if (!catalog.contains(code)) {
            throw new PermissionRuleException(Rule.UNKNOWN_PERMISSION, Set.of(code), "not in the catalogue");
        }
        requireNoLockout(definition, code);
        for (FactoryPack target : BasePacks.linked(definition)) {
            PermissionPack pack = locked(target);
            markSeen(target, code);
            if (!pack.getPermissions().contains(code)) {
                continue;
            }
            Set<String> permissions = new HashSet<>(pack.getPermissions());
            permissions.remove(code);
            changed(pack, permissions, actorId, REMOVED, code);
        }
    }

    /**
     * Reads the latest changes to the base packs.
     *
     * @param actorId who reads them
     * @param limit how many, at most {@value #MAX_HISTORY}
     * @return the entries, newest first
     */
    @Transactional(readOnly = true)
    public List<HistoryEntry> history(UUID actorId, int limit) {
        platformActor(actorId, UsersPermissions.PLATFORM_ACCESS_READ);
        List<PermissionAuditEntry> entries = audit.findByOrganizationIdIsNullAndOperationInOrderByCreatedAtDesc(
                HISTORY_ACTIONS, PageRequest.of(0, Math.max(1, Math.min(limit, MAX_HISTORY))));
        Map<UUID, String> packKeys = store.packs().findAllById(entries.stream().map(PermissionAuditEntry::getPackId)
                        .filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(PermissionPack::getId, PermissionPack::getKey));
        Map<UUID, User> actors = store.users().findAllById(entries.stream().map(PermissionAuditEntry::getActorUserId)
                        .filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        return entries.stream().map(entry -> new HistoryEntry(entry.getId(), packKeys.get(entry.getPackId()),
                entry.getDetail(), entry.getOperation(), entry.getActorUserId(),
                name(actors.get(entry.getActorUserId())), entry.getCreatedAt())).toList();
    }

    private void changed(PermissionPack pack, Set<String> permissions, UUID actorId, String operation, String code) {
        pack.replacePermissions(permissions, clock.instant());
        store.packs().save(pack);
        versions.advance(store.assignments().findUserIdsByPackId(pack.getId()));
        events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, pack.getId(), null, actorId,
                operation, code));
    }

    private void markSeen(FactoryPack pack, String code) {
        PermissionCatalogSeenCode.Key key = new PermissionCatalogSeenCode.Key(pack.name(), code);
        if (!seen.existsById(key)) {
            seen.save(PermissionCatalogSeenCode.of(pack.name(), code, clock.instant()));
        }
    }

    private static void requireNoLockout(FactoryPack pack, String code) {
        if (pack == FactoryPack.PLATFORM_SUPER_ADMIN && UsersPermissions.PLATFORM_BASE_PACKS_WRITE.equals(code)) {
            throw new PermissionRuleException(Rule.LAST_PLATFORM_ADMIN, Set.of(code),
                    "the platform pack must keep the permission that edits the base packs");
        }
        if ((pack == FactoryPack.ADMIN || pack == FactoryPack.ORG_ADMIN) && ORGANIZATION_GOVERNANCE.contains(code)) {
            throw new PermissionRuleException(Rule.LAST_ORG_ADMIN, Set.of(code),
                    "the administrator pack must keep the permissions that manage packs and access");
        }
    }

    private PermissionPack locked(FactoryPack definition) {
        PermissionPack pack = store.packs().findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(definition.name())
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
        return store.packs().findByIdForUpdate(pack.getId())
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
    }

    private void platformActor(UUID actorId, String required) {
        EffectivePermissionService.Snapshot actor = effective.snapshot(actorId)
                .orElseThrow(() -> new PermissionRuleException(Rule.NOT_FOUND, Set.of(), "not found"));
        if (actor.organizationId() != null || !actor.permissions().contains(required)) {
            throw new PermissionRuleException(Rule.MISSING_PERMISSION, Set.of(required), "the actor lacks " + required);
        }
    }

    private static String name(User user) {
        if (user == null) {
            return null;
        }
        String full = ((user.getFirstNames() == null ? "" : user.getFirstNames()) + " "
                + (user.getLastNames() == null ? "" : user.getLastNames())).trim();
        return full.isEmpty() ? null : full;
    }
}
