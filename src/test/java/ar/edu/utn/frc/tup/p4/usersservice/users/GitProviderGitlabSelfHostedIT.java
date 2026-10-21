package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A self-hosted GitLab: the base URL and the scope set in the environment are
 * honored end to end by the adapter registered in the Spring context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class GitProviderGitlabSelfHostedIT extends AbstractIntegrationTest {

    @DynamicPropertySource
    static void withCredentials(DynamicPropertyRegistry registry) {
        registry.add("users.git-providers.gitlab.enabled", () -> "true");
        registry.add("users.git-providers.gitlab.client-id", () -> "cid-test");
        registry.add("users.git-providers.gitlab.client-secret", () -> "secret-test");
        registry.add("users.git-providers.gitlab.redirect-uri", () -> "http://front/vinculacion/callback");
        registry.add("users.git-providers.gitlab.scope", () -> "read_user openid");
        registry.add("users.git-providers.gitlab.base-url", () -> "https://git.example.test/");
    }

    @Autowired List<GitProviderClient> clients;

    @Test
    void base_url_and_scope_come_from_the_configuration() {
        assertThat(clients).hasSize(1);
        assertThat(clients.get(0).authorizationUrl("st").toString())
                .startsWith("https://git.example.test/oauth/authorize");
        assertThat(clients.get(0).authorizationUrl("st").getQuery()).contains("scope=read_user openid");
    }
}
