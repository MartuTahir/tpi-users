package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityConfigTest {

    @Test
    void passwordEncoderDefaultsToProductionStrengthWhenPropertyIsAbsent() {
        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext(SecurityConfig.class)) {
            PasswordEncoder encoder = context.getBean(PasswordEncoder.class);

            assertThat(encoder.encode("test-password")).startsWith("$2a$12$");
        }
    }
}
