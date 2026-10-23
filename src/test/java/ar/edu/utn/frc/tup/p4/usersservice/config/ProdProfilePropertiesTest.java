package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Guards the prod profile: with no environment variables set, every
 * environment-specific key must fail to resolve instead of falling back to a
 * development value.
 */
class ProdProfilePropertiesTest {

    /** Keys that must come from the environment in prod, and the variable behind each. */
    private static final String[][] REQUIRED = {
            {"spring.datasource.url", "DB_URL"},
            {"spring.datasource.password", "DB_PASSWORD"},
            {"spring.data.redis.host", "REDIS_HOST"},
            {"spring.kafka.bootstrap-servers", "KAFKA_SERVERS"},
            {"eureka.client.service-url.defaultZone", "EUREKA_URL"},
            {"users.storage.endpoint", "S3_ENDPOINT"},
            {"users.jwt.active-kid", "JWT_ACTIVE_KID"},
            {"users.bootstrap.email", "ADMIN_BOOTSTRAP_EMAIL"},
    };

    @Test
    void prodWithoutEnvironmentRefusesEveryRequiredKey() throws IOException {
        MockEnvironment env = prodEnvironment();

        for (String[] entry : REQUIRED) {
            assertThatThrownBy(() -> env.getProperty(entry[0]))
                    .as("%s must not resolve without %s", entry[0], entry[1])
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void prodResolvesRequiredKeysOnlyFromTheEnvironment() throws IOException {
        MockEnvironment env = prodEnvironment();
        for (String[] entry : REQUIRED) {
            env.setProperty(entry[1], "from-" + entry[1].toLowerCase());
        }
        env.setProperty("db-password", "vault-password");

        assertThat(env.getProperty("spring.datasource.url")).isEqualTo("from-db_url");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("vault-password");
        assertThat(env.getProperty("users.jwt.active-kid")).isEqualTo("from-jwt_active_kid");
        assertThat(env.getProperty("users.bootstrap.email")).isEqualTo("from-admin_bootstrap_email");
    }

    @Test
    void prodDisablesApiDocsAndGeoDownloadByDefault() throws IOException {
        MockEnvironment env = prodEnvironment();

        assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(env.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
        assertThat(env.getProperty("app.geo.auto-download")).isEqualTo("false");
    }

    @Test
    void prodNeverFallsBackToDevelopmentKid() throws IOException {
        MockEnvironment env = prodEnvironment();
        env.setProperty("JWT_ACTIVE_KID", "2026-10");

        assertThat(env.getProperty("users.jwt.active-kid")).isNotEqualTo("dev");
    }

    /**
     * Environment with the prod profile on top of the base properties and no
     * environment variables: MockEnvironment reads no system variables, so the
     * result does not depend on the machine running the test.
     */
    private static MockEnvironment prodEnvironment() throws IOException {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.getPropertySources().addFirst(
                new ResourcePropertySource(new ClassPathResource("application-prod.properties")));
        env.getPropertySources().addLast(
                new ResourcePropertySource(new ClassPathResource("application.properties")));
        return env;
    }
}
