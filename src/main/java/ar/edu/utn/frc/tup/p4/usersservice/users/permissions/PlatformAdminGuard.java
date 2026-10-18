package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionFactsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Serializes platform access changes that could remove the final active
 * super-admin.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Service
public class PlatformAdminGuard {

    /** Factory-pack key that marks a platform super-administrator. */
    private static final String SUPER_ADMIN_PACK = "PLATFORM_SUPER_ADMIN";

    /** Platform account rows used to serialize account-state changes. */
    private final UserRepository users;

    /** Platform super-administrator pack. */
    private final PermissionPackRepository packs;

    /** Assignments that determine platform administrator membership. */
    private final UserPackAssignmentRepository assignments;

    /** Current denials, read after the platform lock is acquired. */
    private final PermissionFactsRepository facts;

    /** Flushes mutations before checking the administrator invariant. */
    private final EntityManager entityManager;

    /**
     * Creates the guard.
     *
     * @param userRepository platform account rows
     * @param packRepository platform factory packs
     * @param assignmentRepository pack assignments
     * @param factsRepository current permission denials
     * @param manager flushes mutations before checking the invariant
     */
    public PlatformAdminGuard(UserRepository userRepository, PermissionPackRepository packRepository,
                              UserPackAssignmentRepository assignmentRepository,
                              PermissionFactsRepository factsRepository, EntityManager manager) {
        this.users = userRepository;
        this.packs = packRepository;
        this.assignments = assignmentRepository;
        this.facts = factsRepository;
        this.entityManager = manager;
    }

    /**
     * Whether a pack is the platform super-admin factory pack.
     *
     * @param pack candidate pack
     * @return {@code true} when it is the platform super-admin pack
     */
    public boolean isSuperAdminPack(PermissionPack pack) {
        return pack.getOrganizationId() == null && SUPER_ADMIN_PACK.equals(pack.getKey());
    }

    /**
     * Runs a mutation under a lock on the platform account rows.
     *
     * @param change pack or account-state mutation to validate
     * @throws PermissionRuleException when the change removes the final active
     *     super-admin
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void run(Runnable change) {
        List<User> before = users.lockPlatformAccounts();
        boolean hadActiveSuperAdmin = hasActiveSuperAdmin(before);
        change.run();
        entityManager.flush();
        List<User> after = users.findByOrganizationIdAndDeletedAtIsNullOrderByCreatedAtDesc(null);
        if (hadActiveSuperAdmin && !hasActiveSuperAdmin(after)) {
            throw new PermissionRuleException(PermissionRuleException.Rule.LAST_PLATFORM_ADMIN,
                    Set.of(), "the change would leave the platform without an active super-admin");
        }
    }

    private boolean hasActiveSuperAdmin(List<User> accounts) {
        PermissionPack pack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(SUPER_ADMIN_PACK).orElse(null);
        if (pack == null) {
            return false;
        }
        Set<UUID> holders = Set.copyOf(assignments.findUserIdsByPackId(pack.getId()));
        if (holders.isEmpty()) {
            return false;
        }
        Set<UUID> deniedAdministrators = facts.denialsOf(holders, UserPermissionGrant.Effect.DENY).stream()
                .filter(denial -> pack.getPermissions().contains(denial.getPermissionCode()))
                .map(PermissionFactsRepository.DenialFacts::getUserId)
                .collect(Collectors.toSet());
        return accounts.stream().anyMatch(user -> user.getAccountStatus() == AccountStatus.ACTIVE
                && holders.contains(user.getId()) && !deniedAdministrators.contains(user.getId()));
    }
}
