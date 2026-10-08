package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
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
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-53: a STUDENT's GitHub link must carry the account e-mail as the primary
 * verified GitHub address; GitHub's error says who owns the account when it is
 * taken, without naming them; and the onboarding screen can list and fix links
 * while {@code first_login} is still true. Runs the full start → callback flow
 * over HTTP against a fake provider.
 */
@Import(GitProviderEmailMatchIT.FakeProvider.Config.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GitProviderEmailMatchIT extends AbstractIntegrationTest {

    /** Fake adapter with a controllable verified e-mail and stable account id. */
    static class FakeProvider implements GitProviderClient {
        final AtomicReference<String> authorEmail = new AtomicReference<>("author@example.test");
        final AtomicReference<String> externalUserId = new AtomicReference<>("ext-" + UUID.randomUUID());

        @Override
        public GitProvider provider() { return GitProvider.GITHUB; }

        @Override
        public URI authorizationUrl(String state) {
            return URI.create("https://github.test/login/oauth/authorize?state=" + state);
        }

        @Override
        public GitProviderIdentity exchange(String authorizationCode) {
            return new GitProviderIdentity(externalUserId.get(), "octocat", authorEmail.get());
        }

        @Configuration
        static class Config {
            @Bean
            FakeProvider fakeProvider() { return new FakeProvider(); }
        }
    }

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired GitProviderLinkRepository links;
    @Autowired FakeProvider fake;

    /** One provider account per test: a shared id would collide across methods. */
    @BeforeEach
    void freshProviderState() {
        fake.authorEmail.set("author@example.test");
        fake.externalUserId.set("ext-" + UUID.randomUUID());
    }

    private User activeUser(String tag, Role role) {
        User u = User.create("Ada", "Lovelace", tag + "-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(u);
    }

    private HttpResponse<String> post(String path, UUID userId, String role, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", role);
        if (body == null) {
            b.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            b.POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, UUID userId, String role)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", role)
                .GET().build();
        return CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, UUID userId, String role)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("X-Principal-Type", "user")
                .header("X-User-Id", userId.toString())
                .header("X-User-Roles", role)
                .DELETE().build();
        return CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private String startState(UUID userId, String role) throws Exception {
        var res = post("/api/users/me/git-links/GITHUB/start", userId, role, null);
        assertThat(res.statusCode()).as("start: %s", res.body()).isEqualTo(200);
        String url = JSON.readTree(res.body()).get("authorization_url").asText();
        int i = url.indexOf("state=");
        String state = url.substring(i + "state=".length());
        int amp = state.indexOf('&');
        return amp < 0 ? state : state.substring(0, amp);
    }

    private HttpResponse<String> callback(UUID userId, String role, String code, String state)
            throws Exception {
        return post("/api/users/me/git-links/GITHUB/callback", userId, role,
                "{\"code\":\"" + code + "\",\"state\":\"" + state + "\"}");
    }

    /** A matching e-mail links even when GitHub reports it with other casing. */
    @Test
    void a_matching_github_email_links_despite_case_differences() throws Exception {
        User u = activeUser("match", Role.STUDENT);
        fake.authorEmail.set(u.getEmail().toUpperCase(Locale.ROOT));

        var res = callback(u.getId(), "STUDENT", "code-" + UUID.randomUUID(),
                startState(u.getId(), "STUDENT"));

        assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
        assertThat(res.body()).contains("octocat");
        assertThat(links.findByUserIdAndDeletedAtIsNull(u.getId())).hasSize(1);
        assertThat(users.findById(u.getId()).orElseThrow().getGithubUsername()).isEqualTo("octocat");
    }

    /**
     * A mismatched e-mail is a named 409 with masked addresses, stores nothing,
     * and leaves the student able to retry with a fresh {@code start}: the
     * burned state is not a lockout.
     */
    @Test
    void a_mismatched_email_is_a_masked_409_and_does_not_block_a_retry() throws Exception {
        User u = activeUser("mismatch", Role.STUDENT);
        fake.authorEmail.set("Roberto@FRC.UTN.EDU.AR");

        var refused = callback(u.getId(), "STUDENT", "code-1", startState(u.getId(), "STUDENT"));

        assertThat(refused.statusCode()).isEqualTo(409);
        JsonNode body = JSON.readTree(refused.body());
        assertThat(body.get("type").asText()).endsWith("github-email-mismatch");
        assertThat(body.get("provider").asText()).isEqualTo("GITHUB");
        assertThat(body.get("provider_username").asText()).isEqualTo("octocat");
        assertThat(body.get("provider_email").asText()).isEqualTo("r***@frc.utn.edu.ar");
        assertThat(body.get("account_email").asText())
                .isEqualTo("m***" + u.getEmail().substring(u.getEmail().indexOf('@')));
        assertThat(refused.body()).doesNotContain("roberto@frc.utn.edu.ar", u.getEmail());
        assertThat(links.findByUserIdAndDeletedAtIsNull(u.getId())).isEmpty();

        // The burned state does not block: a new start + callback with the
        // fixed GitHub address links normally.
        fake.authorEmail.set(u.getEmail());
        var retry = callback(u.getId(), "STUDENT", "code-2", startState(u.getId(), "STUDENT"));

        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(200);
        assertThat(links.findByUserIdAndDeletedAtIsNull(u.getId())).hasSize(1);
    }

    /** A GitHub account owned by another person says so in Spanish, without naming them. */
    @Test
    void a_github_account_taken_by_another_person_is_explained_in_spanish() throws Exception {
        User first = activeUser("taken-a", Role.STUDENT);
        fake.externalUserId.set("shared-ext-" + UUID.randomUUID());
        fake.authorEmail.set(first.getEmail());
        assertThat(callback(first.getId(), "STUDENT", "code-1", startState(first.getId(), "STUDENT"))
                .statusCode()).isEqualTo(200);

        User second = activeUser("taken-b", Role.STUDENT);
        fake.authorEmail.set(second.getEmail());

        var res = callback(second.getId(), "STUDENT", "code-2", startState(second.getId(), "STUDENT"));

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("provider-account-taken");
        assertThat(res.body()).contains("Esa cuenta de GitHub ya está vinculada a otra cuenta.");
        assertThat(res.body()).doesNotContain(first.getEmail(), first.getId().toString());
        assertThat(links.findByUserIdAndDeletedAtIsNull(second.getId())).isEmpty();
    }

    /** The rule is scoped to STUDENT accounts: staff keep linking any verified address. */
    @Test
    void a_professor_links_a_github_account_with_another_verified_email() throws Exception {
        User prof = activeUser("prof", Role.PROFESSOR);
        fake.authorEmail.set("personal-professor@example.test");

        var res = callback(prof.getId(), "PROFESSOR", "code-1", startState(prof.getId(), "PROFESSOR"));

        assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
        assertThat(links.findByUserIdAndDeletedAtIsNull(prof.getId())).hasSize(1);
    }

    /**
     * While first_login is pending, GET and DELETE keep working (DEC-53) but a
     * non-exempt route still answers 403 onboarding-pending.
     */
    @Test
    void git_link_routes_work_during_onboarding_while_the_gate_still_blocks_others() throws Exception {
        User u = activeUser("gate", Role.STUDENT);
        assertThat(users.findById(u.getId()).orElseThrow().isFirstLogin()).isTrue();

        var empty = get("/api/users/me/git-links", u.getId(), "STUDENT");
        assertThat(empty.statusCode()).as(empty.body()).isEqualTo(200);
        assertThat(JSON.readTree(empty.body()).size()).isZero();

        var blocked = get("/api/users/me/access-history", u.getId(), "STUDENT");
        assertThat(blocked.statusCode()).isEqualTo(403);
        assertThat(blocked.body()).contains("onboarding-pending");

        links.saveAndFlush(GitProviderLink.create(
                u.getId(), GitProvider.GITHUB, "ext-gate-" + UUID.randomUUID(), "octocat", u.getEmail()));
        var listed = get("/api/users/me/git-links", u.getId(), "STUDENT");
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(listed.body()).size()).isOne();

        var unlink = delete("/api/users/me/git-links/GITHUB", u.getId(), "STUDENT");
        assertThat(unlink.statusCode()).as(unlink.body()).isEqualTo(204);
        assertThat(links.findByUserIdAndDeletedAtIsNull(u.getId())).isEmpty();
    }
}
