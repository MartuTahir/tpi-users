package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GitLab counterpart of GitProviderKillSwitchIT: {@code enabled=false} is a real
 * kill switch. Credentials left behind in the environment must not keep the
 * endpoints alive, and they must not enable any other provider either.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GitProviderGitlabKillSwitchIT extends AbstractIntegrationTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void credentialsButDisabled(DynamicPropertyRegistry registry) {
        registry.add("users.git-providers.gitlab.enabled", () -> "false");
        registry.add("users.git-providers.gitlab.client-id", () -> "cid-test");
        registry.add("users.git-providers.gitlab.client-secret", () -> "secret-test");
        registry.add("users.git-providers.gitlab.redirect-uri", () -> "http://front/vinculacion/callback");
    }

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired(required = false) GitProviderClient gitlab;

    @Test
    void credentials_alone_do_not_keep_gitlab_linking_alive() throws Exception {
        assertThat(gitlab).as("disabled wins over the credentials").isNull();

        HttpResponse<String> res = start("GITLAB");

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("provider-not-supported");
    }

    @Test
    void gitlab_credentials_do_not_enable_github() throws Exception {
        HttpResponse<String> res = start("GITHUB");

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("provider-not-supported");
    }

    private HttpResponse<String> start(String provider) throws Exception {
        User u = User.create("Ada", "L", "gitlabkill-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(u);

        return CLIENT.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/me/git-links/" + provider + "/start"))
                .header("X-Principal-Type", "user")
                .header("X-User-Id", u.getId().toString())
                .header("X-User-Roles", "STUDENT")
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
