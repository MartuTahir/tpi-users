package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationPackOverride;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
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
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SystemPackOverridesTest {

    @Mock private UserRepository users;
    @Mock private PermissionPackRepository packs;
    @Mock private UserPackAssignmentRepository assignments;
    @Mock private UserPermissionGrantRepository grants;
    @Mock private OrganizationPackOverrideRepository overrides;
    @Mock private EffectivePermissionService effective;
    @Mock private AccessVersionService versions;
    @Mock private ApplicationEventPublisher events;

    private UUID organizationId;
    private UUID actorId;
    private PermissionPack professor;
    private SystemPackOverrides service;
    private String extra;
    private String removed;

    @BeforeEach
    void setUp() throws IOException {
        organizationId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        professor = PermissionPack.system(FactoryPack.PROFESSOR.name(), "Professor", AccountKind.ORGANIZATION,
                FactoryPack.PROFESSOR.permissions(), Instant.now());
        removed = FactoryPack.PROFESSOR.permissions().stream().sorted().findFirst().orElseThrow();
        extra = FactoryPack.ADMIN.permissions().stream()
                .filter(code -> !FactoryPack.PROFESSOR.permissions().contains(code)).sorted().findFirst().orElseThrow();
        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        service = new SystemPackOverrides(new PermissionStore(users, packs, assignments, grants, overrides),
                effective, versions, catalog, Clock.systemUTC(), events);
    }

    private void actorHolds(Set<String> permissions) {
        when(effective.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationId, 0, permissions)));
    }

    private void packLocked(PermissionPack pack) {
        when(packs.findByIdForUpdate(pack.getId())).thenReturn(Optional.of(pack));
    }

    @Test
    void anOverrideChangesOnlyTheOrganizationAndNotifiesItsHoldersOnly() {
        Set<String> actorPermissions = new HashSet<>(FactoryPack.ADMIN.permissions());
        actorHolds(actorPermissions);
        packLocked(professor);
        Set<String> wanted = new HashSet<>(professor.getPermissions());
        wanted.remove(removed);
        wanted.add(extra);
        when(overrides.findByOrganizationIdAndPackId(organizationId, professor.getId())).thenReturn(Optional.empty());
        User mine = User.createForOrganization(organizationId, "A", "B", "a@example.test", "h", Role.PROFESSOR, "v1");
        User other = User.createForOrganization(UUID.randomUUID(), "C", "D", "c@example.test", "h", Role.PROFESSOR,
                "v1");
        when(assignments.findUserIdsByPackId(professor.getId())).thenReturn(List.of(mine.getId(), other.getId()));
        when(users.findAllById(List.of(mine.getId(), other.getId()))).thenReturn(List.of(mine, other));

        service.replace(actorId, professor.getId(), wanted);

        ArgumentCaptor<OrganizationPackOverride> saved = ArgumentCaptor.forClass(OrganizationPackOverride.class);
        verify(overrides).save(saved.capture());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(organizationId);
        assertThat(saved.getValue().getPermissions()).isEqualTo(wanted);
        assertThat(professor.getPermissions()).doesNotContain(extra).contains(removed);
        verify(versions).advance(List.of(mine.getId()));
        ArgumentCaptor<AccessChanged> change = ArgumentCaptor.forClass(AccessChanged.class);
        verify(events).publishEvent(change.capture());
        assertThat(change.getValue().organizationId()).isEqualTo(organizationId);
        assertThat(change.getValue().packId()).isEqualTo(professor.getId());
    }

    @Test
    void theActorCannotAddAPermissionTheyDoNotHold() {
        actorHolds(Set.of(UsersPermissions.PACK_WRITE));
        packLocked(professor);
        Set<String> wanted = new HashSet<>(professor.getPermissions());
        wanted.add(extra);

        assertThatThrownBy(() -> service.replace(actorId, professor.getId(), wanted))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(PermissionRuleException.Rule.ESCALATION));
        verify(overrides, never()).save(any());
    }

    @Test
    void restoringTheFactoryPackDoesNotRequireTheActorToHoldWhatComesBack() {
        Set<String> held = new HashSet<>(FactoryPack.ADMIN.permissions());
        held.remove(removed);
        actorHolds(held);
        packLocked(professor);
        Set<String> withoutRemoved = new HashSet<>(professor.getPermissions());
        withoutRemoved.remove(removed);
        OrganizationPackOverride existing = OrganizationPackOverride.of(organizationId, professor.getId(),
                withoutRemoved, actorId, Instant.now());
        when(overrides.findByOrganizationIdAndPackId(organizationId, professor.getId()))
                .thenReturn(Optional.of(existing));
        when(assignments.findUserIdsByPackId(professor.getId())).thenReturn(List.of());
        when(users.findAllById(anyList())).thenReturn(List.of());

        service.reset(actorId, professor.getId());

        verify(overrides).delete(existing);
        verify(events).publishEvent(any(AccessChanged.class));
    }

    @Test
    void givingBackAFactoryPermissionTheActorDoesNotHoldIsAllowed() {
        Set<String> held = new HashSet<>(FactoryPack.ADMIN.permissions());
        held.remove(removed);
        actorHolds(held);
        packLocked(professor);
        Set<String> current = new HashSet<>(professor.getPermissions());
        current.remove(removed);
        String alsoRemoved = current.stream().filter(code -> !UsersPermissions.PACK_WRITE.equals(code)).sorted()
                .findFirst().orElseThrow();
        current.remove(alsoRemoved);
        OrganizationPackOverride existing = OrganizationPackOverride.of(organizationId, professor.getId(),
                current, actorId, Instant.now());
        when(overrides.findByOrganizationIdAndPackId(organizationId, professor.getId()))
                .thenReturn(Optional.of(existing));
        when(assignments.findUserIdsByPackId(professor.getId())).thenReturn(List.of());
        when(users.findAllById(anyList())).thenReturn(List.of());
        Set<String> wanted = new HashSet<>(current);
        wanted.add(removed);

        service.replace(actorId, professor.getId(), wanted);

        assertThat(existing.getPermissions()).isEqualTo(wanted);
        verify(overrides, never()).delete(any());
    }

    @Test
    void anUnknownPermissionIsRejected() {
        actorHolds(Set.of(UsersPermissions.PACK_WRITE));
        packLocked(professor);

        assertThatThrownBy(() -> service.replace(actorId, professor.getId(), Set.of("nope.nothing.read")))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(PermissionRuleException.Rule.UNKNOWN_PERMISSION));
    }

    @Test
    void theAdministratorPackKeepsThePermissionsThatManagePacksAndAccess() {
        PermissionPack admin = PermissionPack.system(FactoryPack.ADMIN.name(), "Admin", AccountKind.ORGANIZATION,
                FactoryPack.ADMIN.permissions(), Instant.now());
        actorHolds(new HashSet<>(FactoryPack.ADMIN.permissions()));
        packLocked(admin);
        Set<String> wanted = new HashSet<>(admin.getPermissions());
        wanted.remove(UsersPermissions.PACK_WRITE);

        assertThatThrownBy(() -> service.replace(actorId, admin.getId(), wanted))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(PermissionRuleException.Rule.LAST_ORG_ADMIN));
        verify(overrides, never()).save(any());
    }

    @Test
    void givingBackTheFactoryPermissionsRemovesTheOverride() {
        Set<String> held = new HashSet<>(FactoryPack.ADMIN.permissions());
        held.addAll(FactoryPack.PROFESSOR.permissions());
        actorHolds(held);
        packLocked(professor);
        OrganizationPackOverride existing = OrganizationPackOverride.of(organizationId, professor.getId(),
                Set.of(removed), actorId, Instant.now());
        when(overrides.findByOrganizationIdAndPackId(organizationId, professor.getId()))
                .thenReturn(Optional.of(existing));
        when(assignments.findUserIdsByPackId(professor.getId())).thenReturn(List.of());
        when(users.findAllById(anyList())).thenReturn(List.of());

        service.replace(actorId, professor.getId(), professor.getPermissions());

        verify(overrides).delete(existing);
    }

    @Test
    void thePlatformFactoryPackIsNotEditable() {
        PermissionPack platform = PermissionPack.system(FactoryPack.PLATFORM_SUPER_ADMIN.name(), "Platform",
                AccountKind.PLATFORM, FactoryPack.PLATFORM_SUPER_ADMIN.permissions(), Instant.now());
        actorHolds(Set.of(UsersPermissions.PACK_WRITE));
        packLocked(platform);
        when(packs.findByIdAndDeletedAtIsNull(platform.getId())).thenReturn(Optional.of(platform));

        assertThat(service.isEditable(platform.getId())).isFalse();
        assertThatThrownBy(() -> service.replace(actorId, platform.getId(), Set.of()))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(PermissionRuleException.Rule.NOT_FOUND));
    }

    @Test
    void anActorWithoutPackWriteIsRejected() {
        actorHolds(Set.of(UsersPermissions.PACK_READ));

        assertThatThrownBy(() -> service.replace(actorId, professor.getId(), Set.of()))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(PermissionRuleException.Rule.MISSING_PERMISSION));
    }

    @Test
    void theStoreResolvesTheOverrideOfTheHoldersOrganizationOnly() {
        PermissionStore store = new PermissionStore(users, packs, assignments, grants, overrides);
        OrganizationPackOverride mine = OrganizationPackOverride.of(organizationId, professor.getId(),
                Set.of(removed), actorId, Instant.now());
        UUID otherOrganization = UUID.randomUUID();
        when(overrides.findByOrganizationIdAndPackId(organizationId, professor.getId())).thenReturn(Optional.of(mine));
        when(overrides.findByOrganizationIdAndPackId(otherOrganization, professor.getId()))
                .thenReturn(Optional.empty());

        assertThat(store.permissionsOf(professor, organizationId)).containsExactly(removed);
        assertThat(store.permissionsOf(professor, otherOrganization)).isEqualTo(professor.getPermissions());
        assertThat(store.permissionsOf(professor, null)).isEqualTo(professor.getPermissions());
    }
}
