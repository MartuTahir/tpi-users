package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.UsersServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual Boot non-web startup must reach the console guard and close without issuance. */
class AdminEmergencyRecoveryStartupIT extends AbstractIntegrationTest {

    @Autowired private Environment environment;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void nonWebBootStartupFailsClosedWithoutAnInteractiveConsole() {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code", Long.class);
        AtomicReference<ConfigurableApplicationContext> started = new AtomicReference<>();
        SpringApplication application = new SpringApplication(UsersServiceApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setRegisterShutdownHook(false);
        application.setAdditionalProfiles("test");
        application.addInitializers(context -> {
            started.set(context);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("emergency", properties()));
        });

        assertThatThrownBy(() -> application.run("--users.admin-emergency-recovery.run=true",
                "--spring.main.web-application-type=none"))
                .hasStackTraceContaining("interactive console");
        assertThat(started.get()).isNotNull().satisfies(context -> assertThat(context.isActive()).isFalse());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code", Long.class)).isEqualTo(before);
    }

    private Map<String, Object> properties() {
        Map<String, Object> properties = new HashMap<>();
        for (String key : new String[]{"spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.data.redis.host", "spring.data.redis.port", "users.jwt.private-key-path",
                "users.jwt.public-keys-dir", "users.jwt.active-kid"}) {
            properties.put(key, environment.getRequiredProperty(key));
        }
        for (String key : new String[]{"users.bootstrap.enabled", "users.breakglass.run", "users.outbox.poller-enabled",
                "users.courses.reconcile-enabled", "users.kafka.listener-auto-startup", "app.geo.auto-download",
                "users.whitelist.requests.expiration-job-enabled", "users.login-history.purge-enabled", "eureka.client.enabled"}) {
            properties.put(key, "false");
        }
        return properties;
    }
}
