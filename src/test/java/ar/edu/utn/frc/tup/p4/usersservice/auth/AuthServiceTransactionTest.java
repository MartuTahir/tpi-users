package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU #4068 - the two-argument {@code verifyTwoFactor} delegates to the
 * three-argument one through {@code this}, which skips the Spring proxy. It
 * only runs in a transaction if it carries the annotation itself, and the login
 * history waits for that transaction to commit.
 */
class AuthServiceTransactionTest {

    @Test
    void both_forms_of_verify_two_factor_run_in_a_transaction() throws NoSuchMethodException {
        var twoArguments = AuthService.class.getMethod("verifyTwoFactor", String.class, String.class);
        var threeArguments = AuthService.class.getMethod("verifyTwoFactor", String.class, String.class,
                ClientContext.class);

        assertThat(twoArguments.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(threeArguments.isAnnotationPresent(Transactional.class)).isTrue();
    }
}
