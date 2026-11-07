package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GitLab counterpart of GitProviderLinkIT: the full start and callback flow
 * against HTTP, with a fake GitLab adapter. No other provider is registered in
 * this context.
 */
@Import(GitProviderGitlabLinkIT.FakeGitlab.Config.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GitProviderGitlabLinkIT extends AbstractIntegrationTest {

    /** Fake adapter: canned identity, toggleable exchange failure. */
    static class FakeGitlab implements GitProviderClient {
        final AtomicBoolean failExchange = new AtomicBoolean(false);
        final AtomicReference<String> externalId = new AtomicReference<>("4242");
        final AtomicReference<String> authorEmail = new AtomicReference<>("ada@gitlab.test");

        @Override
        public GitProvider provider() { return GitProvider.GITLAB; }

        @Override
        public URI authorizationUrl(String state) {
            return URI.create("https://gitlab.test/oauth/authorize?state=" + state);
        }

        @Override
        public GitProviderIdentity exchange(String authorizationCode) {
            if (failExchange.get()) throw ApiException.providerUnavailable(GitProvider.GITLAB);
            return new GitProviderIdentity(externalId.get(), "ada", authorEmail.get());
        }

        @Configuration
        static class Config {
            @Bean
            FakeGitlab fakeGitlab() { return new FakeGitlab(); }
        }
    }

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService tokenService;
    @Autowired FakeGitlab fake;
    @Autowired GitProviderLinkRepository links;

    /** Links persist across tests in the same database, so each test gets its own GitLab account. */
    @BeforeEach
    void freshGitlabAccount() {
        fake.externalId.set("gl-" + UUID.randomUUID());
        fake.failExchange.set(false);
    }

    private User activeUser(String tag) {
        User u = User.create("Ada", "Lovelace", "gitlablink-" + tag + "-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(u);
    }

    private User insideUser(String tag) {
        User u = activeUser(tag);
        u.changePassword("$2a$12$h");
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return users.saveAndFlush(u);
    }

    private HttpResponse<String> post(String path, UUID userId, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", "STUDENT");
        if (body == null) {
            b.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            b.POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, UUID userId) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", "STUDENT")
                .GET().build();
        return CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, UUID userId) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", "STUDENT")
                .DELETE().build();
        return CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private String stateFrom(String authorizationUrl) {
        String prefix = "state=";
        int i = authorizationUrl.indexOf(prefix);
        assertThat(i).as("authorizationUrl carries the state: %s", authorizationUrl).isNotNegative();
        String state = authorizationUrl.substring(i + prefix.length());
        int amp = state.indexOf('&');
        return amp < 0 ? state : state.substring(0, amp);
    }

    private String startState(UUID userId) throws Exception {
        var res = post("/api/users/me/git-links/GITLAB/start", userId, null);
        assertThat(res.statusCode()).isEqualTo(200);
        return stateFrom(JSON.readTree(res.body()).get("authorization_url").asText());
    }

    private HttpResponse<String> callback(UUID userId, String code, String state) throws Exception {
        // The default rule compares the GitLab e-mail with the account e-mail; the fake answers
        // with the account's own address so these plumbing tests exercise the production default.
        fake.authorEmail.set(users.findById(userId).orElseThrow().getEmail());
        return post("/api/users/me/git-links/GITLAB/callback", userId,
                "{\"code\":\"" + code + "\",\"state\":\"" + state + "\"}");
    }

    @Test
    void start_returns_the_gitlab_url_and_stores_the_state() throws Exception {
        User u = activeUser("start");
        var res = post("/api/users/me/git-links/GITLAB/start", u.getId(), null);

        assertThat(res.statusCode()).isEqualTo(200);
        String url = JSON.readTree(res.body()).get("authorization_url").asText();
        assertThat(url).startsWith("https://gitlab.test/");
        String state = stateFrom(url);
        // The state is a signed token bound to the account, its organization and the provider.
        var verified = tokenService.verifyProviderState(state);
        assertThat(verified.userId()).isEqualTo(u.getId());
        assertThat(verified.organizationId()).isEqualTo(u.getOrganizationId());
        assertThat(verified.provider()).isEqualTo("GITLAB");
        assertThat(ephemeral.find("oauth:provider-state:" + verified.jti())).isPresent();
    }

    @Test
    void full_flow_persists_the_link_and_leaves_github_username_alone() throws Exception {
        User u = insideUser("full");
        String state = startState(u.getId());

        var res = callback(u.getId(), "code-" + UUID.randomUUID(), state);

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(res.body());
        assertThat(body.get("provider").asText()).isEqualTo("GITLAB");
        assertThat(body.get("username").asText()).isEqualTo("ada");
        JsonNode listed = JSON.readTree(get("/api/users/me/git-links", u.getId()).body());
        assertThat(listed.size()).isOne();
        assertThat(listed.get(0).get("provider").asText()).isEqualTo("GITLAB");
        assertThat(listed.get(0).get("username").asText()).isEqualTo("ada");
        assertThat(listed.get(0).get("linked_at").asText()).isNotBlank();
        assertThat(users.findById(u.getId()).orElseThrow().getGithubUsername()).isNull();
        var active = links.findByUserIdAndDeletedAtIsNull(u.getId());
        assertThat(active).hasSize(1);
        assertThat(active.get(0).getAuthorEmail()).isEqualTo(users.findById(u.getId()).orElseThrow().getEmail());
    }

    @Test
    void a_gitlab_email_that_differs_from_the_account_is_409_and_stores_nothing() throws Exception {
        User u = insideUser("mismatch");
        String state = startState(u.getId());
        // Not through callback(): that helper aligns the fake e-mail with the account.
        fake.authorEmail.set("personal@example.test");

        var res = post("/api/users/me/git-links/GITLAB/callback", u.getId(),
                "{\"code\":\"code-x\",\"state\":\"" + state + "\"}");

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("github-email-mismatch").contains("GITLAB");
        assertThat(res.body()).doesNotContain("personal@example.test");
        assertThat(links.findByUserIdAndDeletedAtIsNull(u.getId())).isEmpty();
    }

    @Test
    void onboarding_closes_after_the_gitlab_link() throws Exception {
        User u = activeUser("onboarding");
        u.completeOnboarding(true);
        users.saveAndFlush(u);
        String state = startState(u.getId());

        var res = callback(u.getId(), "code-" + UUID.randomUUID(), state);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(users.findById(u.getId()).orElseThrow().isFirstLogin()).isFalse();
    }

    @Test
    void a_github_state_is_refused_on_the_gitlab_callback() throws Exception {
        User u = activeUser("ghstate");
        String state = ephemeral.issueProviderState(u.getId(), u.getOrganizationId(), "GITHUB",
                Duration.ofMinutes(5));

        var res = callback(u.getId(), "code-x", state);

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("invalid-link-state");
    }

    @Test
    void a_gitlab_state_is_refused_on_the_github_callback() throws Exception {
        User u = activeUser("glstate");
        String state = startState(u.getId());

        var res = post("/api/users/me/git-links/GITHUB/callback", u.getId(),
                "{\"code\":\"code-x\",\"state\":\"" + state + "\"}");

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("provider-not-supported");
    }

    @Test
    void state_of_another_user_is_409() throws Exception {
        User a = activeUser("mismatchA");
        User b = activeUser("mismatchB");
        String state = startState(a.getId());

        var res = callback(b.getId(), "code-x", state);

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("link-user-mismatch");
    }

    @Test
    void state_is_single_use() throws Exception {
        User u = activeUser("single");
        String code = "code-" + UUID.randomUUID();
        String state = startState(u.getId());

        assertThat(callback(u.getId(), code, state).statusCode()).isEqualTo(200);
        var retry = callback(u.getId(), code, state);

        assertThat(retry.statusCode()).isEqualTo(400);
        assertThat(retry.body()).contains("invalid-link-state");
    }

    @Test
    void start_with_an_active_link_is_409() throws Exception {
        User u = insideUser("already");
        assertThat(callback(u.getId(), "code-1", startState(u.getId())).statusCode()).isEqualTo(200);

        var res = post("/api/users/me/git-links/GITLAB/start", u.getId(), null);

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("provider-already-linked");
    }

    @Test
    void the_same_gitlab_account_cannot_be_linked_by_two_users() throws Exception {
        User a = insideUser("takenA");
        User b = insideUser("takenB");
        assertThat(callback(a.getId(), "code-1", startState(a.getId())).statusCode()).isEqualTo(200);

        var res = callback(b.getId(), "code-2", startState(b.getId()));

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("provider-account-taken");
    }

    @Test
    void delete_unlinks_and_allows_relink() throws Exception {
        User u = insideUser("relink");
        assertThat(callback(u.getId(), "code-1", startState(u.getId())).statusCode()).isEqualTo(200);

        var deleted = delete("/api/users/me/git-links/GITLAB", u.getId());

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(JSON.readTree(get("/api/users/me/git-links", u.getId()).body()).size()).isZero();
        assertThat(callback(u.getId(), "code-2", startState(u.getId())).statusCode()).isEqualTo(200);
    }

    @Test
    void delete_without_link_is_404() throws Exception {
        User u = insideUser("nolink");

        var res = delete("/api/users/me/git-links/GITLAB", u.getId());

        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(res.body()).contains("provider-not-linked");
    }

    @Test
    void adapter_failure_burns_the_state() throws Exception {
        User u = activeUser("burn");
        String code = "code-" + UUID.randomUUID();
        String state = startState(u.getId());
        fake.failExchange.set(true);
        try {
            var res = callback(u.getId(), code, state);
            assertThat(res.statusCode()).isEqualTo(502);
            assertThat(res.body()).contains("provider-unavailable");
        } finally {
            fake.failExchange.set(false);
        }

        var retry = callback(u.getId(), code, state);
        assertThat(retry.statusCode()).isEqualTo(400);
        assertThat(retry.body()).contains("invalid-link-state");
    }

    @Test
    void unknown_provider_is_400() throws Exception {
        User u = activeUser("unknownprov");

        var res = post("/api/users/me/git-links/NOPE/start", u.getId(), null);

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("provider-not-supported");
    }
}
