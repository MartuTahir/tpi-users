package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * The routine that gives an account the access its role label stands for: the
 * system pack with the same name. It is for the system (account creation and
 * the environment seed), so it makes no escalation check, and it never assigns
 * {@code ORG_ADMIN} or {@code PLATFORM_SUPER_ADMIN} on its own: those are
 * given explicitly.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class InitialPackAssignment {

    /** Packs. */
    private final PermissionPackRepository packs;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Versions. */
    private final AccessVersionService versions;

    /** Source of the assignment instant. */
    private final Clock clock;

    /** Publishes audit and invalidation when a platform provisions an administrator pack. */
    private final ApplicationEventPublisher applicationEvents;

    /**
     * Creates the routine.
     *
     * @param packRepository packs
     * @param assignmentRepository packs given to accounts
     * @param versionService versions
     * @param timeSource source of the assignment instant
     * @param eventPublisher publishes audit and invalidation events
     */
    public InitialPackAssignment(PermissionPackRepository packRepository,
                                 UserPackAssignmentRepository assignmentRepository, AccessVersionService versionService,
                                 Clock timeSource, ApplicationEventPublisher eventPublisher) {
        this.packs = packRepository;
        this.assignments = assignmentRepository;
        this.versions = versionService;
        this.clock = timeSource;
        this.applicationEvents = eventPublisher;
    }

    /**
     * Gives an account the pack that matches its role label.
     *
     * @param userId the account
     * @param role its role label
     */
    @Transactional
    public void forRole(UUID userId, Role role) {
        give(userId, FactoryPack.forRole(role.name()));
    }

    /**
     * Gives a newly created organization account the pack of its role and any
     * configured organization default. A platform account gets only its
     * configured platform default; its factory pack remains explicit.
     *
     * @param userId the new account
     * @param organizationId its organization, null for a platform account
     * @param role its role label
     */
    @Transactional
    public void forNewAccount(UUID userId, UUID organizationId, Role role) {
        if (organizationId != null) {
            forRole(userId, role);
        }
        AccountKind kind = organizationId == null ? AccountKind.PLATFORM : AccountKind.ORGANIZATION;
        String defaultRole = organizationId == null ? FactoryPack.PLATFORM_SUPER_ADMIN.name() : role.name();
        packs.findByOrganizationIdAndHolderKindAndDefaultForRoleAndDeletedAtIsNull(
                organizationId, kind, defaultRole).ifPresent(pack -> {
                    UserPackAssignment.Key key = new UserPackAssignment.Key(userId, pack.getId());
                    if (!assignments.existsById(key)) {
                        assignments.save(UserPackAssignment.of(userId, pack.getId(), null, clock.instant()));
                        versions.advance(List.of(userId));
                    }
                });
    }

    /**
     * Gives an account one of the factory packs explicitly, such as
     * {@code ORG_ADMIN} for the first administrator of an organization.
     *
     * @param userId the account
     * @param pack the pack to give
     */
    @Transactional
    public void give(UUID userId, FactoryPack pack) {
        give(userId, pack, null, null);
    }

    /**
     * Gives an explicitly provisioned pack and records a platform grant when it is the initial ORG_ADMIN pack.
     *
     * @param userId the account receiving the pack
     * @param pack the factory pack
     * @param actorId platform account that issued the initial invitation
     * @param organizationId organization that owns the account
     */
    @Transactional
    public void give(UUID userId, FactoryPack pack, UUID actorId, UUID organizationId) {
        PermissionPack row = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(pack.name())
                .orElseThrow(() -> new IllegalStateException("system pack " + pack + " is not seeded"));
        UserPackAssignment.Key key = new UserPackAssignment.Key(userId, row.getId());
        if (!assignments.existsById(key)) {
            assignments.save(UserPackAssignment.of(userId, row.getId(), null, clock.instant()));
            versions.advance(List.of(userId));
            if (pack == FactoryPack.ORG_ADMIN && actorId != null && organizationId != null) {
                applicationEvents.publishEvent(new AccessChanged(AccessChanged.Scope.USER, userId, null,
                        organizationId, actorId, "ORG_ADMIN_ASSIGNED", FactoryPack.ORG_ADMIN.name()));
            }
        }
    }
}
