package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PermissionAdministrationAssignmentTest {

    @Mock private UserRepository users;
    @Mock private PermissionPackRepository packs;
    @Mock private UserPackAssignmentRepository assignments;
    @Mock private UserPermissionGrantRepository grants;
    @Mock private OrganizationPackOverrideRepository overrides;
    @Mock private EffectivePermissionService effective;
    @Mock private AccessVersionService versions;
    @Mock private AdministratorGuard administrators;
    @Mock private ApplicationEventPublisher events;

    private UUID organizationId;
    private UUID actorId;
    private User target;
    private PermissionAdministration administration;

    @BeforeEach
    void setUp() throws IOException {
        organizationId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        target = User.createForOrganization(organizationId, "Target", "User", "target@example.test", "hash",
                Role.STUDENT, "v1");
        when(users.findById(target.getId())).thenReturn(Optional.of(target));
        when(effective.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationId, 0, Set.of(UsersPermissions.ACCESS_WRITE))));

        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        administration = new PermissionAdministration(new PermissionStore(users, packs, assignments, grants, overrides),
                effective, versions, administrators, catalog, Clock.systemUTC(), events);
    }

    @Test
    void anOrganizationRolePackCanBeAssignedWithoutTheActorHoldingEveryPermission() {
        PermissionPack professor = PermissionPack.system(FactoryPack.PROFESSOR.name(), "Professor",
                AccountKind.ORGANIZATION, FactoryPack.PROFESSOR.permissions(), Instant.now());
        when(packs.findByIdAndDeletedAtIsNull(professor.getId())).thenReturn(Optional.of(professor));
        when(assignments.existsById(any())).thenReturn(false);

        administration.assignPack(actorId, target.getId(), professor.getId());

        verify(assignments).save(any());
        verify(effective, never()).grantsOf(target.getId());
        verify(versions).advance(java.util.List.of(target.getId()));
    }

    @Test
    void aCustomPackStillNeedsToStayWithinTheActorsPermissions() {
        PermissionPack custom = PermissionPack.custom(organizationId, "teacher-tools", "Teacher tools",
                Set.of(UsersPermissions.WHITELIST_REQUESTS_WRITE), actorId, null, Instant.now());
        when(packs.findByIdAndDeletedAtIsNull(custom.getId())).thenReturn(Optional.of(custom));
        when(effective.grantsOf(target.getId())).thenReturn(AccessGrants.none());
        when(assignments.existsById(any())).thenReturn(false);

        assertThatThrownBy(() -> administration.assignPack(actorId, target.getId(), custom.getId()))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.rule())
                                .isEqualTo(PermissionRuleException.Rule.ESCALATION));

        verify(assignments, never()).save(any());
        verify(versions, never()).advance(any());
    }

    @Test
    void aDirectPermissionGrantStillNeedsToStayWithinTheActorsPermissions() {
        when(effective.grantsOf(target.getId())).thenReturn(AccessGrants.none());

        assertThatThrownBy(() -> administration.addPermission(actorId, target.getId(),
                UsersPermissions.WHITELIST_REQUESTS_WRITE))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.rule())
                                .isEqualTo(PermissionRuleException.Rule.ESCALATION));

        verify(grants, never()).save(any());
        verify(versions, never()).advance(any());
    }

    @Test
    void anActorCannotClearAnotherAccountsDenialForAPermissionTheyDoNotHold() {
        String code = "course.attendances.read";
        UserPermissionGrant denial = UserPermissionGrant.of(target.getId(), code,
                UserPermissionGrant.Effect.DENY, actorId, Instant.now());
        when(grants.findByUserIdAndPermissionCode(target.getId(), code)).thenReturn(Optional.of(denial));
        when(effective.grantsOf(target.getId())).thenReturn(new AccessGrants(
                List.of(Set.of(code)), Set.of(), Set.of(code)));

        assertThatThrownBy(() -> administration.clearPermission(actorId, target.getId(), code))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.rule())
                                .isEqualTo(PermissionRuleException.Rule.ESCALATION));

        verify(grants, never()).delete(any());
        verify(versions, never()).advance(any());
    }

    @Test
    void anActorCanClearADenialForAPermissionTheyHold() {
        String code = UsersPermissions.ACCESS_WRITE;
        UserPermissionGrant denial = UserPermissionGrant.of(target.getId(), code,
                UserPermissionGrant.Effect.DENY, actorId, Instant.now());
        when(grants.findByUserIdAndPermissionCode(target.getId(), code)).thenReturn(Optional.of(denial));
        when(effective.grantsOf(target.getId())).thenReturn(new AccessGrants(
                List.of(Set.of(code)), Set.of(), Set.of(code)));
        doAnswer(invocation -> {
            invocation.getArgument(1, Runnable.class).run();
            return null;
        }).when(administrators).run(eq(organizationId), any(Runnable.class));

        administration.clearPermission(actorId, target.getId(), code);

        verify(grants).delete(denial);
        verify(versions).advance(List.of(target.getId()));
    }

    @Test
    void theAdministratorRolePackStillNeedsToStayWithinTheActorsPermissions() {
        PermissionPack admin = PermissionPack.system(FactoryPack.ADMIN.name(), "Admin",
                AccountKind.ORGANIZATION, FactoryPack.ADMIN.permissions(), Instant.now());
        when(packs.findByIdAndDeletedAtIsNull(admin.getId())).thenReturn(Optional.of(admin));
        when(effective.grantsOf(target.getId())).thenReturn(AccessGrants.none());
        when(assignments.existsById(any())).thenReturn(false);

        assertThatThrownBy(() -> administration.assignPack(actorId, target.getId(), admin.getId()))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.rule())
                                .isEqualTo(PermissionRuleException.Rule.ESCALATION));

        verify(assignments, never()).save(any());
    }
}
