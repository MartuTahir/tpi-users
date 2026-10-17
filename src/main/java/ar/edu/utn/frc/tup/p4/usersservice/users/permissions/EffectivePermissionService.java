package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    /** Accounts. */
    private final UserRepository users;

    /** Organizations, for their state. */
    private final OrganizationRepository organizations;

    /** Packs. */
    private final PermissionPackRepository packs;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Permissions added or denied one by one. */
    private final UserPermissionGrantRepository grants;

    /** Version of each result. */
    private final AccessVersionService versions;

    /** The closed list of permissions. */
    private final PermissionCatalog catalog;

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
     * @param userRepository accounts
     * @param organizationRepository organizations
     * @param packRepository packs
     * @param assignmentRepository packs given to accounts
     * @param grantRepository permissions added or denied
     * @param versionService version of each result
     * @param permissionCatalog the closed list of permissions
     */
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public EffectivePermissionService(UserRepository userRepository, OrganizationRepository organizationRepository,
                                      PermissionPackRepository packRepository,
                                      UserPackAssignmentRepository assignmentRepository,
                                      UserPermissionGrantRepository grantRepository, AccessVersionService versionService,
                                      PermissionCatalog permissionCatalog) {
        this.users = userRepository;
        this.organizations = organizationRepository;
        this.packs = packRepository;
        this.assignments = assignmentRepository;
        this.grants = grantRepository;
        this.versions = versionService;
        this.catalog = permissionCatalog;
    }

    /**
     * Calculates the effective permissions of an account.
     *
     * @param userId the account
     * @return the snapshot, or empty when the account does not exist
     */
    @Transactional(readOnly = true)
    public Optional<Snapshot> snapshot(UUID userId) {
        return users.findById(userId).map(user -> {
            Set<String> declared = new HashSet<>(EffectivePermissions.of(grantsOf(userId), usable(user)));
            declared.removeIf(code -> !catalog.contains(code));
            return new Snapshot(userId, user.getOrganizationId(), versions.current(userId), Set.copyOf(declared));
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
        List<UUID> packIds = assignments.findByUserId(userId).stream().map(UserPackAssignment::getPackId).toList();
        List<Set<String>> packPermissions = packs.findByIdInAndDeletedAtIsNull(packIds).stream()
                .map(PermissionPack::getPermissions).toList();
        Set<String> extras = new HashSet<>();
        Set<String> denials = new HashSet<>();
        for (UserPermissionGrant grant : grants.findByUserId(userId)) {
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
