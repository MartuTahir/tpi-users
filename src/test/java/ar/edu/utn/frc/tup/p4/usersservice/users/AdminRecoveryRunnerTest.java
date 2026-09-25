package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminRecoveryCommand;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminRecoveryRunner;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** RF-ROL-04 - executable server-only administrator recovery. */
class AdminRecoveryRunnerTest {

    private final AdminRecoveryCommand recovery = mock(AdminRecoveryCommand.class);
    private final ConfigurableApplicationContext context =
            mock(ConfigurableApplicationContext.class);

    @Test
    void recoveryModeCreatesTheAdminAndStopsTheProcess() {
        String email = "recovery@utn.edu.ar";
        when(recovery.recover(
                "installation-secret",
                "Administrador",
                "Recuperación",
                email,
                "validpassword1"))
                .thenReturn(UUID.randomUUID());
        var runner = new AdminRecoveryRunner(
                recovery, context, "installation-secret", email, "validpassword1");

        runner.run(null);

        verify(recovery).recover(
                "installation-secret",
                "Administrador",
                "Recuperación",
                email,
                "validpassword1");
        verify(context).close();
    }

    @Test
    void missingRecoveryDataFailsWithoutCreatingAnAdmin() {
        var runner = new AdminRecoveryRunner(
                recovery, context, "", "recovery@utn.edu.ar", "validpassword1");

        assertThatThrownBy(() -> runner.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_BREAKGLASS_SECRET");

        verify(recovery, never()).recover(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
        verify(context, never()).close();
    }
}
