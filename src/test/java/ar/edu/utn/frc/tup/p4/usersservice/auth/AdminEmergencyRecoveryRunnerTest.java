package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.cli.AdminEmergencyRecoveryRunner;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyRecoveryService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Headless execution must never issue or reveal an emergency credential. */
class AdminEmergencyRecoveryRunnerTest {

    @Test
    void refusesExecutionWithoutAnInteractiveConsoleAndClosesTheContext() {
        AdminEmergencyRecoveryService service = mock(AdminEmergencyRecoveryService.class);
        ConfigurableApplicationContext context = mock(ConfigurableApplicationContext.class);
        AdminEmergencyRecoveryRunner runner = new AdminEmergencyRecoveryRunner(service, context);
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("interactive console");
        verifyNoInteractions(service);
        verify(context).close();
    }
}
