package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.UsersServiceApplication;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** RF-ROL-04 - the recovery mode starts from the service process and then stops. */
class AdminRecoveryStartupIT extends AbstractIntegrationTest {

    private static final String SECRET = "the-installation-secret";

    @DynamicPropertySource
    static void secretHash(DynamicPropertyRegistry registry) {
        registry.add("users.breakglass.secret-hash",
                () -> new BCryptPasswordEncoder(4).encode(SECRET));
    }

    @Autowired private Environment environment;
    @Autowired private UserRepository users;

    @Test
    void recoveryModeCreatesTheAdminAndStopsThatInstance() {
        String email = "startup-" + UUID.randomUUID() + "@utn.edu.ar";
        SpringApplication application = new SpringApplication(UsersServiceApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setRegisterShutdownHook(false);
        application.setAdditionalProfiles("test");
        application.addInitializers(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("recovery", recoveryProperties(email))));

        ConfigurableApplicationContext recovery = application.run(
                "--users.breakglass.run=true",
                "--spring.main.web-application-type=none");

        assertThat(recovery.isActive()).isFalse();
        assertThat(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, email)).get().satisfies(user -> {
            assertThat(user.getRole()).isEqualTo(Role.ADMIN);
            assertThat(user.getFirstNames()).isEqualTo("Administrador");
            assertThat(user.getLastNames()).isEqualTo("Recuperación");
            assertThat(user.mustChangePassword()).isTrue();
        });
    }

    private Map<String, Object> recoveryProperties(String email) {
        Map<String, Object> properties = new HashMap<>();
        copy(properties, "spring.datasource.url");
        copy(properties, "spring.datasource.username");
        copy(properties, "spring.datasource.password");
        copy(properties, "spring.data.redis.host");
        copy(properties, "spring.data.redis.port");
        copy(properties, "users.jwt.private-key-path");
        copy(properties, "users.jwt.public-keys-dir");
        copy(properties, "users.jwt.active-kid");
        copy(properties, "users.breakglass.secret-hash");
        properties.put("ADMIN_BREAKGLASS_SECRET", SECRET);
        properties.put("ADMIN_BREAKGLASS_EMAIL", email);
        properties.put("ADMIN_BREAKGLASS_PASSWORD", "validpassword1");
        properties.put("users.outbox.poller-enabled", "false");
        properties.put("users.courses.reconcile-enabled", "false");
        properties.put("users.kafka.listener-auto-startup", "false");
        properties.put("eureka.client.enabled", "false");
        properties.put("server.port", "0");
        properties.put("management.server.port", "0");
        return properties;
    }

    private void copy(Map<String, Object> target, String key) {
        target.put(key, environment.getRequiredProperty(key));
    }
}
