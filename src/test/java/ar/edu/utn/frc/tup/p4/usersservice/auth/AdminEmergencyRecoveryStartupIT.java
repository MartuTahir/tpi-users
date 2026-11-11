package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.UsersServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.boot.ApplicationRunner;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import ar.edu.utn.frc.tup.p4.usersservice.auth.cli.AdminEmergencyRecoveryRunner;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsRefresher;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.GlobalParameterChangeListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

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
        AtomicBoolean inspectedBeforeRunners = new AtomicBoolean();
        SpringApplication application = new SpringApplication(UsersServiceApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setRegisterShutdownHook(false);
        application.setAdditionalProfiles("test");
        application.addInitializers(context -> {
            started.set(context);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("emergency", properties()));
        });
        application.addListeners(event -> {
            if (event instanceof ContextRefreshedEvent refreshed) {
                var context = refreshed.getApplicationContext();
                assertThat(context.getBeansOfType(ApplicationRunner.class).values())
                        .anyMatch(AdminEmergencyRecoveryRunner.class::isInstance);
                assertThat(context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainers())
                        .allSatisfy(container -> assertThat(container.isRunning()).isFalse());
                assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class).values())
                        .allSatisfy(processor -> assertThat(processor.getScheduledTasks()).isEmpty());
                 assertThat(context.containsBean("eurekaClient")).isFalse();
                 assertThat(context.getBeansOfType(InstitutionalDomainsRefresher.class)).isEmpty();
                 assertThat(context.getBeansOfType(GlobalParameterChangeListener.class)).isEmpty();
                inspectedBeforeRunners.set(true);
            }
        });

        assertThatThrownBy(() -> application.run("--users.admin-emergency-recovery.run=true",
                "--spring.main.web-application-type=none", "--users.bootstrap.enabled=true",
                "--users.breakglass.run=true", "--users.outbox.poller-enabled=true",
                "--users.kafka.listener-auto-startup=true", "--users.courses.reconcile-enabled=true",
                "--users.whitelist.requests.expiration-job-enabled=true", "--users.login-history.purge-enabled=true",
                "--app.geo.auto-download=true", "--eureka.client.enabled=true",
                "--users.assets.enabled=true", "--users.assets.sweep-enabled=true",
                "--users.organizations.status-reconciliation.enabled=true",
                "--users.terms.activation-job-enabled=true", "--users.outbox.purge.enabled=true"))
                .hasStackTraceContaining("interactive console");
        assertThat(started.get()).isNotNull().satisfies(context -> assertThat(context.isActive()).isFalse());
        assertThat(inspectedBeforeRunners).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code", Long.class)).isEqualTo(before);
    }

    private Map<String, Object> properties() {
        Map<String, Object> properties = new HashMap<>();
        for (String key : new String[]{"spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.data.redis.host", "spring.data.redis.port", "users.jwt.private-key-path",
                "users.jwt.public-keys-dir", "users.jwt.active-kid"}) {
            properties.put(key, environment.getRequiredProperty(key));
        }
        return properties;
    }
}
