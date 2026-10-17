package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Makes the six system packs match their definitions in {@link FactoryPack}.
 * It runs at startup and is idempotent: a missing pack is created, a pack whose
 * permissions differ from the definition is corrected and its holders get a
 * new version. It never assigns a pack to anybody.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "users.breakglass.run", havingValue = "false", matchIfMissing = true)
public class FactoryPackSeeder implements ApplicationRunner {

    /** Startup log. */
    private static final Logger LOG = LoggerFactory.getLogger(FactoryPackSeeder.class);

    /** Packs. */
    private final PermissionPackRepository packs;

    /** Packs given to accounts. */
    private final UserPackAssignmentRepository assignments;

    /** Versions of the accounts whose pack changed. */
    private final AccessVersionService versions;

    /** Source of the creation instant. */
    private final Clock clock;

    /**
     * Creates the seeder.
     *
     * @param packRepository packs
     * @param assignmentRepository packs given to accounts
     * @param versionService versions of the accounts whose pack changed
     * @param timeSource source of the creation instant
     */
    public FactoryPackSeeder(PermissionPackRepository packRepository,
                             UserPackAssignmentRepository assignmentRepository, AccessVersionService versionService,
                             Clock timeSource) {
        this.packs = packRepository;
        this.assignments = assignmentRepository;
        this.versions = versionService;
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

    /** Creates or corrects every system pack so it matches its definition. */
    @Transactional
    public void seed() {
        for (FactoryPack definition : FactoryPack.values()) {
            Optional<PermissionPack> existing = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(
                    definition.name());
            if (existing.isEmpty()) {
                packs.save(PermissionPack.system(definition.name(), definition.name(), definition.kind(),
                        definition.permissions(), clock.instant()));
                LOG.info("system pack created: {}", definition.name());
            } else if (!existing.get().getPermissions().equals(definition.permissions())) {
                PermissionPack pack = existing.get();
                pack.replacePermissions(definition.permissions(), clock.instant());
                packs.save(pack);
                List<UUID> holders = assignments.findUserIdsByPackId(pack.getId());
                versions.advance(holders);
                LOG.info("system pack corrected: {} ({} holders get a new version)", definition.name(),
                        holders.size());
            }
        }
    }
}
