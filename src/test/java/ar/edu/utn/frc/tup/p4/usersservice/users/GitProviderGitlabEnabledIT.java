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
 * GitLab counterpart of GitProviderEnabledIT: enabled AND with a client id, the
 * real adapter registers in the Spring context and reads its settings from the
 * application properties (scope and base URL included).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class GitProviderGitlabEnabledIT extends AbstractIntegrationTest {

    @DynamicPropertySource
    static void withCredentials(DynamicPropertyRegistry registry) {
        registry.add("users.git-providers.gitlab.enabled", () -> "true");
        registry.add("users.git-providers.gitlab.client-id", () -> "cid-test");
        registry.add("users.git-providers.gitlab.client-secret", () -> "secret-test");
        registry.add("users.git-providers.gitlab.redirect-uri", () -> "http://front/vinculacion/callback");
        registry.add("users.git-providers.gitlab.scope", () -> "read_user");
    }

    @Autowired List<GitProviderClient> clients;

    @Test
    void enabled_with_client_id_registers_the_gitlab_adapter_on_gitlab_com() {
        assertThat(clients).hasSize(1);
        assertThat(clients.get(0).provider().name()).isEqualTo("GITLAB");
        assertThat(clients.get(0).authorizationUrl("st").toString())
                .startsWith("https://gitlab.com/oauth/authorize")
                .contains("client_id=cid-test")
                .contains("scope=read_user");
    }
}
