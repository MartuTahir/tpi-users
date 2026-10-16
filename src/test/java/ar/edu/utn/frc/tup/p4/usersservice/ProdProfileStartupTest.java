package ar.edu.utn.frc.tup.p4.usersservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Boots the real application with only the prod profile and none of its
 * environment variables: it must refuse to start. Nothing is reachable at that
 * point, so no database or broker is needed; a dev fallback would make the
 * context try to connect instead.
 */
class ProdProfileStartupTest {

    @Test
    void prodWithEmptyEnvironmentDoesNotStart() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(UsersServiceApplication.class)
                .profiles("prod")
                .web(org.springframework.boot.WebApplicationType.NONE)
                .properties("spring.config.import=", "spring.main.lazy-initialization=false")
                // Command-line arguments outrank the host's environment variables, so blank
                // values here mask whatever the machine exports; the guard reports blank keys too.
                .run("--DB_URL=", "--DB_PASSWORD=", "--db-password=", "--REDIS_HOST=", "--KAFKA_SERVERS=",
                        "--EUREKA_URL=", "--S3_ENDPOINT=", "--JWT_ACTIVE_KID=", "--ADMIN_BOOTSTRAP_EMAIL="))
                .satisfies(failure -> assertThat(rootMessage(failure))
                        .contains("The prod profile requires a non-blank value for")
                        .contains("spring.datasource.url", "users.jwt.active-kid"));
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return String.valueOf(root.getMessage());
    }
}
