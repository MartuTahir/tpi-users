package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.TransactionSystemException;

import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** /me releases a pending onboarding best-effort: losing that race must not fail the read. */
class UserControllerMeTest {

    private final UserService users = mock(UserService.class);
    private final UUID id = UUID.randomUUID();
    private final GatewayPrincipal principal = new GatewayPrincipal("user", id, null);
    private final OrganizationResourceGuard organizationGuard = mock(OrganizationResourceGuard.class);
    private final UserController controller = new UserController(users, organizationGuard);
    private final UserMeResponse fresh = mock(UserMeResponse.class);

    private void releaseFails(RuntimeException failure) {
        doThrow(failure).when(users).releaseOnboardingIfReady(eq(id), any());
        when(users.me(eq(id), nullable(UUID.class), org.mockito.ArgumentMatchers.<Supplier<Boolean>>any()))
                .thenReturn(fresh);
    }

    @Test
    void me_still_answers_when_another_request_released_the_onboarding_first() {
        releaseFails(new ObjectOptimisticLockingFailureException(User.class, id));

        assertThat(controller.me(principal)).isSameAs(fresh);
    }

    @Test
    void me_still_answers_when_the_release_hits_a_deadlock_or_other_data_access_failure() {
        releaseFails(new CannotAcquireLockException("deadlock"));

        assertThat(controller.me(principal)).isSameAs(fresh);
    }

    @Test
    void me_still_answers_when_the_release_fails_at_commit_with_a_transaction_exception() {
        releaseFails(new TransactionSystemException("commit failed"));

        assertThat(controller.me(principal)).isSameAs(fresh);
    }

    @Test
    void a_failure_that_is_neither_data_access_nor_transaction_is_not_swallowed() {
        releaseFails(new IllegalStateException("bug"));

        assertThatThrownBy(() -> controller.me(principal)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void me_reads_after_the_release_so_the_answer_is_the_fresh_row() {
        when(users.me(eq(id), nullable(UUID.class), org.mockito.ArgumentMatchers.<Supplier<Boolean>>any()))
                .thenReturn(fresh);

        controller.me(principal);

        var order = inOrder(users);
        order.verify(users).releaseOnboardingIfReady(eq(id), any());
        order.verify(users).me(eq(id), nullable(UUID.class), org.mockito.ArgumentMatchers.<Supplier<Boolean>>any());
    }

    @Test
    void the_setting_is_read_once_per_request_and_shared_by_the_release_and_the_answer() {
        when(users.gitLinkRequired(nullable(UUID.class))).thenReturn(true);
        doAnswer(call -> ((Supplier<Boolean>) call.getArgument(1)).get())
                .when(users).releaseOnboardingIfReady(eq(id), any());
        when(users.me(eq(id), nullable(UUID.class), org.mockito.ArgumentMatchers.<Supplier<Boolean>>any()))
                .thenAnswer(call -> {
            ((Supplier<Boolean>) call.getArgument(2)).get();
            return fresh;
        });

        controller.me(principal);

        verify(users, times(1)).gitLinkRequired(nullable(UUID.class));
    }
}
