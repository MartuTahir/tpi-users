package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionCatalogSeenCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FactoryPackSeederTest {

    @Mock private PermissionPackRepository packs;
    @Mock private UserPackAssignmentRepository assignments;
    @Mock private AccessVersionService versions;
    @Mock private PermissionCatalogSeenCodeRepository seen;
    @Mock private ApplicationEventPublisher events;

    private final Map<String, PermissionPack> stored = new HashMap<>();
    private final Map<String, Set<String>> seenCodes = new HashMap<>();
    private final List<PermissionPack> saved = new ArrayList<>();
    private final List<PermissionCatalogSeenCode> recorded = new ArrayList<>();
    private FactoryPackSeeder seeder;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        when(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(anyString()))
                .thenAnswer(call -> Optional.ofNullable(stored.get(call.<String>getArgument(0))));
        when(packs.save(any(PermissionPack.class))).thenAnswer(call -> {
            saved.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(seen.findCodesByPackKey(anyString()))
                .thenAnswer(call -> seenCodes.getOrDefault(call.<String>getArgument(0), Set.of()));
        when(seen.saveAll(anyList())).thenAnswer(call -> {
            recorded.addAll(call.getArgument(0));
            return call.getArgument(0);
        });
        seeder = new FactoryPackSeeder(packs, assignments, versions, seen, catalog, events, Clock.systemUTC());
    }

    private PermissionPack store(FactoryPack definition, Set<String> permissions) {
        PermissionPack pack = PermissionPack.system(definition.name(), definition.name(), definition.kind(),
                permissions, Instant.now());
        stored.put(definition.name(), pack);
        return pack;
    }

    private void storeAllAsSeen() {
        for (FactoryPack definition : FactoryPack.values()) {
            store(definition, definition.permissions());
            seenCodes.put(definition.name(), definition.permissions());
        }
    }

    @Test
    void aFreshDatabaseGetsEveryPackWithItsFactoryCodesAndTheCatalogueDefaults() {
        seeder.seed();

        assertThat(saved).hasSize(FactoryPack.values().length);
        PermissionPack platform = saved.stream().filter(p -> p.getKey().equals("PLATFORM_SUPER_ADMIN")).findFirst()
                .orElseThrow();
        assertThat(platform.getPermissions()).isEqualTo(FactoryPack.PLATFORM_SUPER_ADMIN.permissions());
        PermissionPack student = saved.stream().filter(p -> p.getKey().equals("STUDENT")).findFirst().orElseThrow();
        assertThat(student.getPermissions()).isEqualTo(FactoryPack.STUDENT.permissions());
        assertThat(recorded).extracting(PermissionCatalogSeenCode::getPermissionCode)
                .contains("platform.base-packs.write");
        verify(events, never()).publishEvent(any());
    }

    @Test
    void aFreshDatabaseSeedsTheGitWriteIntoTheAdministratorPacksOnly() {
        seeder.seed();

        PermissionPack admin = saved.stream().filter(p -> p.getKey().equals("ADMIN")).findFirst().orElseThrow();
        PermissionPack orgAdmin = saved.stream().filter(p -> p.getKey().equals("ORG_ADMIN")).findFirst()
                .orElseThrow();
        PermissionPack platform = saved.stream().filter(p -> p.getKey().equals("PLATFORM_SUPER_ADMIN")).findFirst()
                .orElseThrow();
        assertThat(admin.getPermissions()).contains("backoffice.git.write");
        assertThat(orgAdmin.getPermissions()).contains("backoffice.git.write");
        assertThat(platform.getPermissions()).doesNotContain("backoffice.git.write");
    }

    @Test
    void aPlatformPairAlreadySeenStaysBecauseTheSeederCannotRemoveIt() {
        storeAllAsSeen();
        Set<String> legacy = new HashSet<>(FactoryPack.PLATFORM_SUPER_ADMIN.permissions());
        legacy.add("backoffice.git.write");
        PermissionPack platform = store(FactoryPack.PLATFORM_SUPER_ADMIN, legacy);
        seenCodes.put(FactoryPack.PLATFORM_SUPER_ADMIN.name(), Set.copyOf(legacy));

        seeder.seed();

        assertThat(platform.getPermissions()).contains("backoffice.git.write");
        assertThat(recorded).isEmpty();
    }

    @Test
    void aPackNeverReconciledIsAlignedOnceWithoutAuditEvents() {
        storeAllAsSeen();
        seenCodes.remove(FactoryPack.GESTOR.name());
        Set<String> outdated = new HashSet<>(FactoryPack.GESTOR.permissions());
        String missing = outdated.iterator().next();
        outdated.remove(missing);
        outdated.add("course.surveys.respond");
        PermissionPack gestor = store(FactoryPack.GESTOR, outdated);
        UUID holder = UUID.randomUUID();
        when(assignments.findUserIdsByPackId(gestor.getId())).thenReturn(List.of(holder));

        seeder.seed();

        assertThat(gestor.getPermissions()).isEqualTo(FactoryPack.GESTOR.permissions());
        verify(versions).advance(List.of(holder));
        verify(events, never()).publishEvent(any());
        assertThat(recorded).hasSize(FactoryPack.GESTOR.permissions().size());
    }

    @Test
    void aCodeRemovedByThePlatformStaysRemovedAndAnExtraCodeIsKept() {
        storeAllAsSeen();
        Set<String> edited = new HashSet<>(FactoryPack.PROFESSOR.permissions());
        String removed = "course.surveys.read";
        edited.remove(removed);
        edited.add("course.stats.read");
        PermissionPack professor = store(FactoryPack.PROFESSOR, edited);

        seeder.seed();

        assertThat(professor.getPermissions()).doesNotContain(removed).contains("course.stats.read");
        assertThat(saved).isEmpty();
        assertThat(recorded).isEmpty();
        verify(versions, never()).advance(anyList());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void aCodeNeverSeenIsSeededOnceWithItsAuditLine() {
        storeAllAsSeen();
        String missing = "users.platform-settings.write";
        Set<String> platformPermissions = new HashSet<>(FactoryPack.PLATFORM_SUPER_ADMIN.permissions());
        platformPermissions.remove(missing);
        seenCodes.put(FactoryPack.PLATFORM_SUPER_ADMIN.name(), Set.copyOf(platformPermissions));
        PermissionPack platform = store(FactoryPack.PLATFORM_SUPER_ADMIN, Set.copyOf(platformPermissions));
        UUID holder = UUID.randomUUID();
        when(assignments.findUserIdsByPackId(platform.getId())).thenReturn(List.of(holder));

        seeder.seed();

        assertThat(platform.getPermissions()).contains(missing);
        verify(versions).advance(List.of(holder));
        ArgumentCaptor<AccessChanged> change = ArgumentCaptor.forClass(AccessChanged.class);
        verify(events).publishEvent(change.capture());
        assertThat(change.getValue().operation()).isEqualTo(FactoryPackSeeder.SEEDED);
        assertThat(change.getValue().detail()).isEqualTo(missing);
        assertThat(change.getValue().packId()).isEqualTo(platform.getId());
        assertThat(change.getValue().actorId()).isNull();
        assertThat(recorded).extracting(PermissionCatalogSeenCode::getPermissionCode).containsExactly(missing);
    }

    @Test
    void aSecondRunChangesNothing() {
        storeAllAsSeen();

        seeder.seed();

        assertThat(saved).isEmpty();
        assertThat(recorded).isEmpty();
        verify(events, never()).publishEvent(any());
    }

    @Test
    void adminDefaultsAlsoReachTheOrgAdminMarker() {
        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }

        Map<String, Set<String>> defaults = BasePacks.catalogDefaults(catalog);

        assertThat(defaults.get("ADMIN")).contains("backoffice.git.write");
        assertThat(defaults.get("ORG_ADMIN")).isEqualTo(defaults.get("ADMIN"))
                .contains("course.stats.read", "backoffice.git.write");
        for (FactoryPack pack : FactoryPack.values()) {
            assertThat(defaults.getOrDefault(pack.name(), Set.of())).as(pack.name()).isEqualTo(pack.permissions());
        }
    }
}
