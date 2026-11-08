package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProdConfigurationGuardTest {

    @Test
    void refusesToStartWithoutAnyVariableAndNamesEveryKey() throws IOException {
        ProdConfigurationGuard guard = guardOver(prodEnvironment());

        assertThatThrownBy(() -> guard.postProcessBeanFactory(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll(ProdConfigurationGuard.REQUIRED_KEYS.toArray(String[]::new));
    }

    @Test
    void refusesAVariableThatIsSetButEmpty() throws IOException {
        MockEnvironment env = withAllVariables(prodEnvironment());
        env.setProperty("JWT_ACTIVE_KID", "");

        assertThatThrownBy(() -> guardOver(env).postProcessBeanFactory(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("users.jwt.active-kid")
                .hasMessageNotContaining("spring.datasource.url");
    }

    @Test
    void startsWhenEveryVariableIsSet() throws IOException {
        MockEnvironment env = withAllVariables(prodEnvironment());

        assertThatCode(() -> guardOver(env).postProcessBeanFactory(null)).doesNotThrowAnyException();
    }

    private static ProdConfigurationGuard guardOver(MockEnvironment env) {
        ProdConfigurationGuard guard = new ProdConfigurationGuard();
        guard.setEnvironment(env);
        return guard;
    }

    private static MockEnvironment withAllVariables(MockEnvironment env) {
        env.setProperty("DB_URL", "jdbc:mysql://db:3306/users");
        env.setProperty("DB_PASSWORD", "secret");
        env.setProperty("REDIS_HOST", "redis");
        env.setProperty("KAFKA_SERVERS", "kafka:9092");
        env.setProperty("EUREKA_URL", "http://eureka:8761/eureka/");
        env.setProperty("S3_ENDPOINT", "http://s3:3900");
        env.setProperty("JWT_ACTIVE_KID", "2026-10");
        env.setProperty("ADMIN_BOOTSTRAP_EMAIL", "admin@example.org");
        env.setProperty("PRIVACY_SEAL_KEY", "c2VhbC1rZXktZm9yLXRlc3RzLTMyLWJ5dGVzLWxvbmch");
        env.setProperty("PRIVACY_LEGAJO_PEPPER", "pepper");
        return env;
    }

    /** Prod profile over the base file; MockEnvironment reads no system variables. */
    private static MockEnvironment prodEnvironment() throws IOException {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(
                new ResourcePropertySource(new ClassPathResource("application-prod.properties")));
        env.getPropertySources().addLast(
                new ResourcePropertySource(new ClassPathResource("application.properties")));
        return env;
    }
}
