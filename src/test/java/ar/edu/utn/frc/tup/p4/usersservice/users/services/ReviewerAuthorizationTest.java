package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Direct service callers must use one active persisted actor lookup, regardless of HTTP claims. */
class ReviewerAuthorizationTest {
    private final UserRepository users = mock(UserRepository.class);
    private final ReviewerAuthorization policy = new ReviewerAuthorization(users);

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "GESTOR"})
    void allowed_persisted_roles_return_the_actor_without_another_lookup(Role role) {
        User actor = User.create("Review", "Actor", "review@example.com", "hash", role, "v1");
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        assertThat(policy.requireReviewer(actor.getId())).isSameAs(actor);
        verify(users).findByIdAndDeletedAtIsNull(actor.getId());
        verifyNoMoreInteractions(users);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PROFESSOR", "STUDENT"})
    void other_persisted_roles_are_access_denied(Role role) {
        User actor = User.create("Review", "Actor", "review@example.com", "hash", role, "v1");
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        assertThatThrownBy(() -> policy.requireReviewer(actor.getId())).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        verify(users).findByIdAndDeletedAtIsNull(actor.getId());
        verifyNoMoreInteractions(users);
    }

    @Test
    void an_unknown_or_soft_deleted_actor_is_access_denied() {
        UUID id = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> policy.requireReviewer(id)).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        verify(users).findByIdAndDeletedAtIsNull(id);
        verifyNoMoreInteractions(users);
    }
}
