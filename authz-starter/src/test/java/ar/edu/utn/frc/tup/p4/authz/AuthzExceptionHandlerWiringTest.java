package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** Guards the component-scan path: hosts whose root package contains the starter instantiate the advice directly. */
class AuthzExceptionHandlerWiringTest {

    @Test
    void componentScannedAdviceUsesTheProblemFactoryConstructor() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AuthzProblemFactory.class, () -> mock(AuthzProblemFactory.class));
            context.register(AuthzExceptionHandler.class);
            context.refresh();

            assertThat(context.getBean(AuthzExceptionHandler.class)).isNotNull();
        }
    }
}
