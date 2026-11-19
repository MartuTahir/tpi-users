package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionFactsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The one calculation of what an account may do: its packs plus the added
 * permissions minus the denied ones, nothing for an account that is not
 * usable, and only permissions the catalogue still declares.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Service
public class EffectivePermissionService {

    /** Accounts, packs, assignments and grants. */
    private final PermissionStore store;

    /** Organizations, for their state. */
    private final OrganizationRepository organizations;

    /** Version of each result. */
    private final AccessVersionService versions;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

    /** Fresh scalar reads, for support sessions. */
    private final PermissionFactsRepository facts;

    /** The current instant. */
    private final Clock clock;

    /**
     * What an account may do right now.
     *
     * @param userId the account
     * @param organizationId its organization, null for a platform account
     * @param version the version of this result
     * @param permissions the effective permissions
     */
    public record Snapshot(UUID userId, UUID organizationId, long version, Set<String> permissions) {
    }

    /**
     * Creates the service.
     *
     * @param permissionStore accounts, packs, assignments and grants
     * @param organizationRepository organizations
     * @param versionService version of each result
     * @param permissionCatalog the closed list of permissions
     * @param factsRepository fresh scalar reads
     * @param timeSource the current instant
     */
    public EffectivePermissionService(PermissionStore permissionStore, OrganizationRepository organizationRepository,
                                      AccessVersionService versionService, PermissionCatalog permissionCatalog,
                                      PermissionFactsRepository factsRepository, Clock timeSource) {
        this.store = permissionStore;
        this.organizations = organizationRepository;
        this.versions = versionService;
        this.catalog = permissionCatalog;
        this.facts = factsRepository;
        this.clock = timeSource;
    }

    /**
     * Calculates the effective permissions of an account.
     *
     * @param userId the account
     * @return the snapshot, or empty when the account does not exist
     */
    @Transactional(readOnly = true)
    public Optional<Snapshot> snapshot(UUID userId) {
        return store.users().findById(userId).map(user -> {
            boolean usable = usable(user);
            Set<String> declared = new HashSet<>(EffectivePermissions.of(grantsOf(userId), usable));
            String scope = (user.getOrganizationId() == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION).scope();
            declared.removeIf(code -> catalog.find(code).filter(entry -> scope.equals(entry.scope())).isEmpty());
            long version = versions.current(userId);
            if (usable && user.getOrganizationId() == null && declared.contains(UsersPermissions.PLATFORM_SUPPORT_ACCESS)) {
                Optional<Snapshot> support = supportSnapshot(userId, version);
                if (support.isPresent()) {
                    return support.get();
                }
            }
            return new Snapshot(userId, user.getOrganizationId(), version, Set.copyOf(declared));
        });
    }

    // While a platform person has a live support session on a grant, the answer is the granted
    // organization and only the read permissions of its scope (S1): the limit lives here.
    private Optional<Snapshot> supportSnapshot(UUID userId, long version) {
        return facts.supportOrganizations(userId, clock.instant()).stream().findFirst().map(organizationId -> {
            boolean active = organizations.findById(organizationId)
                    .map(organization -> organization.getStatus() == Organization.Status.ACTIVE).orElse(false);
            Set<String> reads = active ? catalog.entries().stream()
                    .filter(entry -> AccountKind.ORGANIZATION.scope().equals(entry.scope()))
                    .map(PermissionCatalog.Entry::code).filter(code -> code.endsWith(".read"))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()) : Set.of();
            return new Snapshot(userId, organizationId, version, reads);
        });
    }

    /**
     * Reads what an account was given, without combining it.
     *
     * @param userId the account
     * @return its packs, added permissions and denials
     */
    @Transactional(readOnly = true)
    public AccessGrants grantsOf(UUID userId) {
        List<UUID> packIds = store.assignments().findByUserId(userId).stream().map(UserPackAssignment::getPackId).toList();
        UUID organizationId = store.users().findById(userId).map(User::getOrganizationId).orElse(null);
        List<Set<String>> packPermissions = store.packs().findByIdInAndDeletedAtIsNull(packIds).stream()
                .map(pack -> store.permissionsOf(pack, organizationId)).toList();
        Set<String> extras = new HashSet<>();
        Set<String> denials = new HashSet<>();
        for (UserPermissionGrant grant : store.grants().findByUserId(userId)) {
            (grant.getEffect() == UserPermissionGrant.Effect.ALLOW ? extras : denials).add(grant.getPermissionCode());
        }
        return new AccessGrants(packPermissions, extras, denials);
    }

    /**
     * Tells whether an account may act at all: active, not deleted and, when
     * it belongs to an organization, that organization is active.
     *
     * @param user the account
     * @return {@code true} when its permissions count
     */
    public boolean usable(User user) {
        if (user.getDeletedAt() != null || user.getAccountStatus() != AccountStatus.ACTIVE) {
            return false;
        }
        UUID organizationId = user.getOrganizationId();
        return organizationId == null || organizations.findById(organizationId)
                .map(organization -> organization.getStatus() == Organization.Status.ACTIVE).orElse(false);
    }
}
