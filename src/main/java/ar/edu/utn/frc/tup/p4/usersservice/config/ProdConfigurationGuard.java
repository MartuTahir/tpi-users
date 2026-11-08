package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Refuses to start the {@code prod} profile when an environment-specific
 * setting is missing or blank.
 *
 * <p>{@code application-prod.properties} declares these keys as {@code ${VAR}}
 * with no default, but that alone does not stop the service: configuration
 * binding leaves an unresolved placeholder as literal text, and a variable set
 * to an empty string resolves to {@code ""}. Both would let the service come up
 * pointing at nothing. This check runs before any bean is created and reports
 * every offending key at once; it never prints a value.
 */
@Component
@Profile("prod")
// The environment arrives through setEnvironment, so there is no constructor to write.
@SuppressWarnings({"PMD.CommentSize", "PMD.AtLeastOneConstructor"})
public final class ProdConfigurationGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    /** Settings that must be supplied by the deployment, never by a default. */
    static final List<String> REQUIRED_KEYS = List.of(
            "spring.datasource.url",
            "spring.datasource.password",
            "spring.data.redis.host",
            "spring.kafka.bootstrap-servers",
            "eureka.client.service-url.defaultZone",
            "users.storage.endpoint",
            "users.jwt.active-kid",
            "users.bootstrap.email",
            "users.privacy.seal-key",
            "users.privacy.legajo-pepper");

    /** Environment the keys are resolved against; set by Spring before the check runs. */
    private Environment environment;

    /**
     * Receives the environment the keys are resolved against.
     *
     * @param springEnvironment environment holding the profile's properties
     */
    @Override
    public void setEnvironment(Environment springEnvironment) {
        this.environment = springEnvironment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> missing = REQUIRED_KEYS.stream().filter(key -> !isSet(key)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("The prod profile requires a non-blank value for: "
                    + String.join(", ", missing) + ". Set the matching environment variables"
                    + " (see application-prod.properties); there are no development defaults.");
        }
    }

    private boolean isSet(String key) {
        try {
            String value = environment.getProperty(key);
            return value != null && !value.isBlank();
        } catch (IllegalArgumentException unresolvedPlaceholder) {
            return false;
        }
    }
}
