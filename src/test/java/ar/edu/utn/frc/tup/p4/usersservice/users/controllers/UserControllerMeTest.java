package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** /me releases a pending onboarding best-effort: losing that race must not fail the read. */
class UserControllerMeTest {

    private final UserService users = mock(UserService.class);
    private final UserController controller = new UserController(users);
    private final UUID id = UUID.randomUUID();
    private final GatewayPrincipal principal = new GatewayPrincipal("user", id, null);

    @Test
    void me_still_answers_when_another_request_released_the_onboarding_first() {
        UserMeResponse fresh = mock(UserMeResponse.class);
        doThrow(new ObjectOptimisticLockingFailureException(User.class, id))
                .when(users).releaseOnboardingIfReady(id);
        when(users.me(id)).thenReturn(fresh);

        assertThat(controller.me(principal)).isSameAs(fresh);
    }

    @Test
    void me_reads_after_the_release_so_the_answer_is_the_fresh_row() {
        when(users.me(any())).thenReturn(mock(UserMeResponse.class));

        controller.me(principal);

        var order = inOrder(users);
        order.verify(users).releaseOnboardingIfReady(id);
        order.verify(users).me(id);
    }
}
