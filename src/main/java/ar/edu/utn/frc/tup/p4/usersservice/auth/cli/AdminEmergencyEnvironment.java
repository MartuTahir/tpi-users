package ar.edu.utn.frc.tup.p4.usersservice.auth.cli;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

/** Isolates the one-shot command before bean creation or lifecycle startup. */
public final class AdminEmergencyEnvironment implements EnvironmentPostProcessor, Ordered {

    /** Infrastructure and unrelated runners that cannot run in the issuance process. */
    private static final String[] DISABLED = {
        "users.bootstrap.enabled", "users.breakglass.run", "users.outbox.poller-enabled",
        "users.kafka.listener-auto-startup", "users.courses.reconcile-enabled",
        "users.whitelist.requests.expiration-job-enabled", "users.login-history.purge-enabled",
        "app.geo.auto-download", "eureka.client.enabled", "spring.cloud.discovery.enabled",
        "spring.cloud.service-registry.auto-registration.enabled", "users.assets.enabled", "users.assets.sweep-enabled",
        "users.organizations.status-reconciliation.enabled", "users.terms.activation-job-enabled",
        "users.outbox.purge.enabled"
    };

    /** Fixed isolation values, prepared before context creation. */
    private final Map<String, Object> isolationProperties;

    /** Creates the early Boot hook, without starting any infrastructure. */
    public AdminEmergencyEnvironment() {
        Map<String, Object> isolated = new HashMap<>();
        for (String key : DISABLED) {
            isolated.put(key, false);
        }
        isolationProperties = Map.copyOf(isolated);
    }

    /** Applies only to explicitly requested non-web emergency issuance. */
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getProperty("users.admin-emergency-recovery.run", Boolean.class, false)) {
            return;
        }
        if (!"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type"))) {
            throw new IllegalStateException("Emergency recovery requires explicit spring.main.web-application-type=none.");
        }
        environment.getPropertySources().addFirst(new MapPropertySource("adminEmergencyIsolation", isolationProperties));
    }

    /** Runs after configuration data has supplied the command's activation flag. */
    @Override
    public int getOrder() {
        return LOWEST_PRECEDENCE;
    }
}
