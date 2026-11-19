package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionFactsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionFactsRepository.DenialFacts;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The platform must always keep one active super administrator that still holds the whole pack. */
class PlatformAdminGuardTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PermissionPackRepository packs = mock(PermissionPackRepository.class);
    private final UserPackAssignmentRepository assignments = mock(UserPackAssignmentRepository.class);
    private final PermissionFactsRepository facts = mock(PermissionFactsRepository.class);
    private final PlatformAdminGuard guard = new PlatformAdminGuard(users, packs, assignments, facts,
            mock(EntityManager.class));
    private final UUID pack = UUID.randomUUID();
    private final List<DenialFacts> denials = new ArrayList<>();

    @BeforeEach
    void superAdminPackGrantsAccountWrite() {
        PermissionPack superAdmin = mock(PermissionPack.class);
        when(superAdmin.getId()).thenReturn(pack);
        when(superAdmin.getPermissions()).thenReturn(Set.of(UsersPermissions.PLATFORM_ACCOUNT_WRITE,
                UsersPermissions.PLATFORM_ACCOUNT_READ));
        when(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN"))
                .thenReturn(Optional.of(superAdmin));
        when(facts.denialsOf(any(), eq(UserPermissionGrant.Effect.DENY))).thenAnswer(call -> List.copyOf(denials));
    }

    private User holder(UUID id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getAccountStatus()).thenReturn(AccountStatus.ACTIVE);
        return user;
    }

    private static DenialFacts denial(UUID user, String code) {
        DenialFacts denial = mock(DenialFacts.class);
        when(denial.getUserId()).thenReturn(user);
        when(denial.getPermissionCode()).thenReturn(code);
        return denial;
    }

    private void holders(User... accounts) {
        when(users.lockPlatformAccounts()).thenReturn(List.of(accounts));
        when(users.findByOrganizationIdAndDeletedAtIsNullOrderByCreatedAtDesc(null)).thenReturn(List.of(accounts));
        List<UUID> ids = new ArrayList<>();
        for (User account : accounts) {
            ids.add(account.getId());
        }
        when(assignments.findUserIdsByPackId(pack)).thenReturn(ids);
    }

    @Test
    void denyingAPackPermissionToTheOnlyAdministratorIsRejected() {
        UUID only = UUID.randomUUID();
        holders(holder(only));

        assertThatThrownBy(() -> guard.run(() -> denials.add(denial(only, UsersPermissions.PLATFORM_ACCOUNT_WRITE))))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.LAST_PLATFORM_ADMIN));
    }

    @Test
    void denyingItToOneOfTwoAdministratorsIsAllowed() {
        UUID first = UUID.randomUUID();
        holders(holder(first), holder(UUID.randomUUID()));

        guard.run(() -> denials.add(denial(first, UsersPermissions.PLATFORM_ACCOUNT_WRITE)));

        assertThat(denials).hasSize(1);
    }

    @Test
    void aDenialOutsideThePackDoesNotCount() {
        UUID only = UUID.randomUUID();
        holders(holder(only));

        guard.run(() -> denials.add(denial(only, UsersPermissions.USERS_READ)));

        assertThat(denials).hasSize(1);
    }
}
