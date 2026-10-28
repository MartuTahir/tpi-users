package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationPackOverride;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationLockRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionFactsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Keeps an organization from losing its last administrator. A change runs
 * under a lock on the organization; if it leaves nobody qualifying where
 * somebody qualified before, the exception rolls the whole transaction back.
 * The counts are read as scalars from the database after the lock is taken, so
 * they include whatever others committed while this transaction waited.
 */
// Javadoc and comments kept whole.
@SuppressWarnings("PMD.CommentSize")
@Service
public class AdministratorGuard {

    /** Key of the system pack that counts as administrator of an organization. */
    public static final String ORG_ADMIN_KEY = "ORG_ADMIN";

    /** Locks the organization. */
    private final OrganizationLockRepository organizations;

    /** Packs. */
    private final PermissionPackRepository packs;

    /** What each organization gives a system pack instead of the factory permissions. */
    private final OrganizationPackOverrideRepository overrides;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Fresh scalar reads. */
    private final PermissionFactsRepository facts;

    /** Flushes the change before it is counted. */
    private final EntityManager entityManager;

    /**
     * Creates the guard.
     *
     * @param organizationLocks locks an organization
     * @param packRepository packs
     * @param overrideRepository organization overrides of system packs
     * @param assignmentRepository packs given to accounts
     * @param factsRepository fresh scalar reads
     * @param manager flushes pending changes
     */
    public AdministratorGuard(OrganizationLockRepository organizationLocks, PermissionPackRepository packRepository,
                              OrganizationPackOverrideRepository overrideRepository,
                              UserPackAssignmentRepository assignmentRepository,
                              PermissionFactsRepository factsRepository, EntityManager manager) {
        this.organizations = organizationLocks;
        this.packs = packRepository;
        this.overrides = overrideRepository;
        this.assignments = assignmentRepository;
        this.facts = factsRepository;
        this.entityManager = manager;
    }

    /**
     * Runs a change under the organization lock and rejects it if it removes
     * the last administrator.
     *
     * @param organizationId the organization whose administrators may change
     * @param change the change to make
     * @throws PermissionRuleException with {@code LAST_ORG_ADMIN} when it would leave none
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void run(UUID organizationId, Runnable change) {
        lock(organizationId);
        List<LastOrgAdminRule.AdminState> before = states(organizationId);
        change.run();
        entityManager.flush();
        LastOrgAdminRule.requireOneLeft(before, states(organizationId));
    }

    /**
     * Rejects the departure of an account (deactivation or deletion) if it is the
     * last administrator. Call it before the departure, inside its transaction.
     *
     * @param organizationId the organization of the account that leaves
     * @param leavingUserId the account that leaves
     * @throws PermissionRuleException with {@code LAST_ORG_ADMIN} when it would leave none
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRemainsWithout(UUID organizationId, UUID leavingUserId) {
        lock(organizationId);
        List<LastOrgAdminRule.AdminState> before = states(organizationId);
        List<LastOrgAdminRule.AdminState> after = before.stream()
                .map(state -> state.accountId().equals(leavingUserId)
                        ? new LastOrgAdminRule.AdminState(state.accountId(), false, state.holdsSystemPack(),
                                state.deniedOnPack())
                        : state)
                .toList();
        LastOrgAdminRule.requireOneLeft(before, after);
    }

    private Set<String> permissionsOf(PermissionPack pack, UUID organizationId) {
        return overrides.findByOrganizationIdAndPackId(organizationId, pack.getId())
                .map(OrganizationPackOverride::getPermissions).orElse(pack.getPermissions());
    }

    private void lock(UUID organizationId) {
        organizations.lock(organizationId).orElseThrow(() -> new PermissionRuleException(
                PermissionRuleException.Rule.NOT_FOUND, Set.of(), "organization not found"));
    }

    /**
     * Lists the accounts of the organization that hold the system pack.
     *
     * @param organizationId the organization
     * @return one state per holder, qualifying or not
     */
    @Transactional(readOnly = true)
    public List<LastOrgAdminRule.AdminState> states(UUID organizationId) {
        return packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(ORG_ADMIN_KEY).map(pack -> {
            List<UUID> holderIds = assignments.findUserIdsByPackId(pack.getId());
            if (holderIds.isEmpty()) {
                return List.<LastOrgAdminRule.AdminState>of();
            }
            Map<UUID, Set<String>> denials = facts.denialsOf(holderIds, UserPermissionGrant.Effect.DENY).stream()
                    .collect(Collectors.groupingBy(PermissionFactsRepository.DenialFacts::getUserId,
                            Collectors.mapping(PermissionFactsRepository.DenialFacts::getPermissionCode,
                                    Collectors.toCollection(HashSet::new))));
            return facts.factsOf(holderIds).stream()
                    .filter(account -> organizationId.equals(account.getOrganizationId()))
                    .map(account -> new LastOrgAdminRule.AdminState(account.getId(),
                            account.getDeletedAt() == null && account.getAccountStatus() == AccountStatus.ACTIVE,
                            true, LastOrgAdminRule.deniedOnPack(permissionsOf(pack, organizationId),
                                    denials.getOrDefault(account.getId(), Set.of()))))
                    .toList();
        }).orElse(List.of());
    }

    /**
     * Tells whether a pack is the system administrator pack.
     *
     * @param pack the pack to test
     * @return {@code true} for the system {@code ORG_ADMIN} pack
     */
    public boolean isOrgAdminPack(PermissionPack pack) {
        return pack.getKind() == PermissionPack.Kind.SYSTEM && ORG_ADMIN_KEY.equals(pack.getKey());
    }
}
