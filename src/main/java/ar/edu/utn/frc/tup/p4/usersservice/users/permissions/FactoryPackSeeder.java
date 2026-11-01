package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionCatalogSeenCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Clock;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Reconciles the six system packs with their definitions at startup. A pack's definition is its codes in
 * {@link FactoryPack} plus the catalogue codes that name it in {@code default_packs}. The reconciliation is
 * idempotent and, once a pack has been reconciled, only additive: each (pack, code) pair is added the first time it
 * is seen and recorded in {@code permission_catalog_seen_codes}, so a code a platform administrator removed from a
 * base pack is never added back. A missing pack is created whole; a pack never reconciled before is aligned to its
 * definition once, as the factory alignment always did. Holders of a changed pack get a new version. It never
 * assigns a pack to anybody.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "users.breakglass.run", havingValue = "false", matchIfMissing = true)
public class FactoryPackSeeder implements ApplicationRunner {

    /** Audit operation of a code the reconciliation added to a base pack. */
    public static final String SEEDED = "base pack permission seeded";

    /** Startup log. */
    private static final Logger LOG = LoggerFactory.getLogger(FactoryPackSeeder.class);

    /** Packs. */
    private final PermissionPackRepository packs;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Versions of the accounts whose pack changed. */
    private final AccessVersionService versions;

    /** Pairs already seen. */
    private final PermissionCatalogSeenCodeRepository seen;

    /** The catalogue and its default packs. */
    private final PermissionCatalog catalog;

    /** Audit and change notification. */
    private final ApplicationEventPublisher events;

    /** Source of the creation instant. */
    private final Clock clock;

    /**
     * Creates the seeder.
     *
     * @param packRepository packs
     * @param assignmentRepository packs given to accounts
     * @param versionService versions of the accounts whose pack changed
     * @param seenRepository pairs already seen
     * @param permissionCatalog the catalogue and its default packs
     * @param eventPublisher audit and change notification
     * @param timeSource source of the creation instant
     */
    // The seeder needs each of these collaborators; grouping them would only hide the dependencies.
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public FactoryPackSeeder(PermissionPackRepository packRepository,
                             UserPackAssignmentRepository assignmentRepository, AccessVersionService versionService,
                             PermissionCatalogSeenCodeRepository seenRepository, PermissionCatalog permissionCatalog,
                             ApplicationEventPublisher eventPublisher, Clock timeSource) {
        this.packs = packRepository;
        this.assignments = assignmentRepository;
        this.versions = versionService;
        this.seen = seenRepository;
        this.catalog = permissionCatalog;
        this.events = eventPublisher;
        this.clock = timeSource;
    }

    /**
     * Seeds the system packs when the application starts.
     *
     * @param args the application arguments, unused
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seed();
    }

    /** Creates, aligns or extends every system pack as its definition and the seen pairs say. */
    @Transactional
    // Each iteration needs its own object: it is the per-target working copy.
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    public void seed() {
        Map<String, Set<String>> defaults = BasePacks.catalogDefaults(catalog);
        for (FactoryPack definition : FactoryPack.values()) {
            Set<String> desired = new HashSet<>(definition.permissions());
            desired.addAll(defaults.getOrDefault(definition.name(), Set.of()));
            Set<String> known = seen.findCodesByPackKey(definition.name());
            Optional<PermissionPack> existing = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(
                    definition.name());
            if (existing.isEmpty()) {
                packs.save(PermissionPack.system(definition.name(), definition.name(), definition.kind(), desired,
                        clock.instant()));
                LOG.info("system pack created: {}", definition.name());
            } else if (known.isEmpty()) {
                align(existing.get(), desired);
            } else {
                extend(existing.get(), desired, known);
            }
            markSeen(definition.name(), desired, known);
        }
    }

    /**
     * Records pairs as seen, so the reconciliation never adds them again.
     *
     * @param packKey key of the system pack
     * @param codes the codes to record
     * @param known the codes already recorded for that pack
     */
    void markSeen(String packKey, Collection<String> codes, Set<String> known) {
        Instant now = clock.instant();
        List<PermissionCatalogSeenCode> fresh = codes.stream().filter(code -> !known.contains(code))
                .map(code -> PermissionCatalogSeenCode.of(packKey, code, now)).toList();
        seen.saveAll(fresh);
    }

    // First reconciliation of a pack that predates the seen pairs: the factory alignment, one last time.
    private void align(PermissionPack pack, Set<String> desired) {
        if (pack.getPermissions().equals(desired)) {
            return;
        }
        pack.replacePermissions(desired, clock.instant());
        packs.save(pack);
        List<UUID> holders = assignments.findUserIdsByPackId(pack.getId());
        versions.advance(holders);
        LOG.info("system pack aligned: {} ({} holders get a new version)", pack.getKey(), holders.size());
    }

    // Each iteration needs its own object: it is the per-target working copy.
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    private void extend(PermissionPack pack, Set<String> desired, Set<String> known) {
        Set<String> added = new TreeSet<>(desired);
        added.removeAll(known);
        added.removeAll(pack.getPermissions());
        if (added.isEmpty()) {
            return;
        }
        Set<String> permissions = new HashSet<>(pack.getPermissions());
        permissions.addAll(added);
        pack.replacePermissions(permissions, clock.instant());
        packs.save(pack);
        List<UUID> holders = assignments.findUserIdsByPackId(pack.getId());
        versions.advance(holders);
        for (String code : added) {
            events.publishEvent(new AccessChanged(AccessChanged.Scope.PACK, null, pack.getId(), null, null,
                    SEEDED, code));
        }
        LOG.info("system pack seeded: {} +{} ({} holders get a new version)", pack.getKey(), added,
                holders.size());
    }
}
