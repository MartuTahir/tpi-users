package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionCatalogSeenCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BasePackAdministrationTest {

    @Mock private UserRepository users;
    @Mock private PermissionPackRepository packs;
    @Mock private UserPackAssignmentRepository assignments;
    @Mock private UserPermissionGrantRepository grants;
    @Mock private OrganizationPackOverrideRepository overrides;
    @Mock private EffectivePermissionService effective;
    @Mock private AccessVersionService versions;
    @Mock private PermissionCatalogSeenCodeRepository seen;
    @Mock private PermissionAuditRepository audit;
    @Mock private ApplicationEventPublisher events;

    private final Map<String, PermissionPack> stored = new HashMap<>();
    private UUID actorId;
    private BasePackAdministration service;

    @BeforeEach
    void setUp() throws IOException {
        actorId = UUID.randomUUID();
        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        for (FactoryPack definition : FactoryPack.values()) {
            PermissionPack pack = PermissionPack.system(definition.name(), definition.name(), definition.kind(),
                    definition.permissions(), Instant.now());
            stored.put(definition.name(), pack);
            when(packs.findByIdForUpdate(pack.getId())).thenReturn(Optional.of(pack));
        }
        when(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(anyString()))
                .thenAnswer(call -> Optional.ofNullable(stored.get(call.<String>getArgument(0))));
        service = new BasePackAdministration(new PermissionStore(users, packs, assignments, grants, overrides),
                effective, versions, catalog, seen, audit, Clock.systemUTC(), events);
    }

    private void actorHolds(UUID organizationId, Set<String> permissions) {
        when(effective.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationId, 0, permissions)));
    }

    private void platformAdmin() {
        actorHolds(null, Set.of(UsersPermissions.PLATFORM_BASE_PACKS_WRITE, UsersPermissions.PLATFORM_ACCESS_READ));
    }

    @Test
    void addingACodeChangesTheBasePackNotifiesItsHoldersAndAuditsTheActor() {
        platformAdmin();
        PermissionPack student = stored.get("STUDENT");
        UUID holder = UUID.randomUUID();
        when(assignments.findUserIdsByPackId(student.getId())).thenReturn(List.of(holder));

        service.add(actorId, "STUDENT", "course.stats.read");

        assertThat(student.getPermissions()).contains("course.stats.read");
        verify(versions).advance(List.of(holder));
        ArgumentCaptor<AccessChanged> change = ArgumentCaptor.forClass(AccessChanged.class);
        verify(events).publishEvent(change.capture());
        assertThat(change.getValue()).isEqualTo(new AccessChanged(AccessChanged.Scope.PACK, null, student.getId(),
                null, actorId, BasePackAdministration.ADDED, "course.stats.read"));
        ArgumentCaptor<PermissionCatalogSeenCode> marked = ArgumentCaptor.forClass(PermissionCatalogSeenCode.class);
        verify(seen).save(marked.capture());
        assertThat(marked.getValue().getPermissionCode()).isEqualTo("course.stats.read");
    }

    @Test
    void anAdminChangeAlsoReachesTheOrgAdminMarker() {
        platformAdmin();

        service.remove(actorId, "ADMIN", "course.stats.read");

        assertThat(stored.get("ADMIN").getPermissions()).doesNotContain("course.stats.read");
        assertThat(stored.get("ORG_ADMIN").getPermissions()).doesNotContain("course.stats.read");
        verify(events, times(2)).publishEvent(any(AccessChanged.class));
    }

    @Test
    void addingACodeThePackHasChangesNothingButMarksItSeen() {
        platformAdmin();
        String held = FactoryPack.PROFESSOR.permissions().iterator().next();

        service.add(actorId, "PROFESSOR", held);

        verify(packs, never()).save(any());
        verify(events, never()).publishEvent(any());
        verify(seen).save(any(PermissionCatalogSeenCode.class));
    }

    @Test
    void aCodeOutsideTheCatalogueIsRejected() {
        platformAdmin();

        assertThatThrownBy(() -> service.add(actorId, "STUDENT", "course.nothing.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.UNKNOWN_PERMISSION));
        assertThatThrownBy(() -> service.remove(actorId, "STUDENT", "course.nothing.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.UNKNOWN_PERMISSION));
    }

    @Test
    void aCodeOfTheOtherScopeIsRejected() {
        platformAdmin();

        assertThatThrownBy(() -> service.add(actorId, "PROFESSOR", UsersPermissions.PLATFORM_BASE_PACKS_WRITE))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.WRONG_SCOPE));
        assertThatThrownBy(() -> service.add(actorId, "PLATFORM_SUPER_ADMIN", "course.stats.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.WRONG_SCOPE));
    }

    @Test
    void thePlatformPackKeepsThePermissionThatEditsTheBasePacks() {
        platformAdmin();
        Set<String> platform = new HashSet<>(stored.get("PLATFORM_SUPER_ADMIN").getPermissions());
        platform.add(UsersPermissions.PLATFORM_BASE_PACKS_WRITE);
        stored.get("PLATFORM_SUPER_ADMIN").replacePermissions(platform, Instant.now());

        assertThatThrownBy(() -> service.remove(actorId, "PLATFORM_SUPER_ADMIN",
                UsersPermissions.PLATFORM_BASE_PACKS_WRITE))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.LAST_PLATFORM_ADMIN));
        assertThat(stored.get("PLATFORM_SUPER_ADMIN").getPermissions())
                .contains(UsersPermissions.PLATFORM_BASE_PACKS_WRITE);
    }

    @Test
    void theAdministratorPacksKeepTheirGovernance() {
        platformAdmin();

        assertThatThrownBy(() -> service.remove(actorId, "ORG_ADMIN", UsersPermissions.PACK_WRITE))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.LAST_ORG_ADMIN));
    }

    @Test
    void onlyAPlatformAccountWithTheCodeMayEdit() {
        actorHolds(null, Set.of(UsersPermissions.PLATFORM_ACCESS_READ, UsersPermissions.PLATFORM_PACK_WRITE));
        assertThatThrownBy(() -> service.add(actorId, "STUDENT", "course.stats.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.MISSING_PERMISSION));

        actorHolds(UUID.randomUUID(), Set.of(UsersPermissions.PLATFORM_BASE_PACKS_WRITE));
        assertThatThrownBy(() -> service.add(actorId, "STUDENT", "course.stats.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.MISSING_PERMISSION));
        verify(events, never()).publishEvent(any());
    }

    @Test
    void anUnknownPackIsNotFound() {
        platformAdmin();

        assertThatThrownBy(() -> service.add(actorId, "SOMEBODY", "course.stats.read"))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.NOT_FOUND));
    }

    @Test
    void theBasePacksAreListedInFactoryOrder() {
        platformAdmin();

        assertThat(service.packs(actorId)).extracting(PermissionPack::getKey)
                .containsExactly("STUDENT", "PROFESSOR", "GESTOR", "ADMIN", "ORG_ADMIN", "PLATFORM_SUPER_ADMIN",
                        "PLATFORM_VIEWER");
    }
}
