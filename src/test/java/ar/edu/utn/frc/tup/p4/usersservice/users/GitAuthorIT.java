package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GitAuthorIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired GitProviderLinkRepository links;

    private final ObjectMapper json = new ObjectMapper();
    private UUID target;

    @BeforeEach
    void seedUser() {
        User user = User.createForOrganization(TUP_ID, "Ana", "Perez",
                "git-author-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        target = users.saveAndFlush(user).getId();
    }

    private HttpResponse<String> request(String scopes) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/profile/" + target + "/git-author"))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "practical-challenge-service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_SCOPES, scopes)
                .GET();
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void scoped_service_gets_only_github_author_fields() throws Exception {
        links.saveAndFlush(GitProviderLink.create(target, GitProvider.GITHUB, target.toString(), "octocat",
                "author@example.test"));

        HttpResponse<String> response = request("MS,users.git-author.read");
        JsonNode body = json.readTree(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.properties().stream().map(java.util.Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder("user_id", "github_username", "author_email");
        assertThat(body.get("user_id").asText()).isEqualTo(target.toString());
        assertThat(body.get("github_username").asText()).isEqualTo("octocat");
        assertThat(body.get("author_email").asText()).isEqualTo("author@example.test");
    }

    @Test
    void service_without_scope_gets_problem_details() throws Exception {
        HttpResponse<String> response = request("MS,users.profile.read");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("content-type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("access-denied");
    }

    @Test
    void missing_github_link_returns_author_contract_with_null_fields() throws Exception {
        HttpResponse<String> response = request("MS,users.git-author.read");
        JsonNode body = json.readTree(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.get("github_username").isNull()).isTrue();
        assertThat(body.get("author_email").isNull()).isTrue();
    }

    @Test
    void bitbucket_link_does_not_appear_as_github_author() throws Exception {
        links.saveAndFlush(GitProviderLink.create(target, GitProvider.BITBUCKET, target.toString(), "nickname",
                "bitbucket@example.test"));

        JsonNode body = json.readTree(request("MS,users.git-author.read").body());

        assertThat(body.get("github_username").isNull()).isTrue();
        assertThat(body.get("author_email").isNull()).isTrue();
    }

    @Test
    void old_github_link_keeps_username_and_has_null_email() throws Exception {
        links.saveAndFlush(GitProviderLink.create(target, GitProvider.GITHUB, target.toString(), "octocat"));

        JsonNode body = json.readTree(request("MS,users.git-author.read").body());

        assertThat(body.get("github_username").asText()).isEqualTo("octocat");
        assertThat(body.get("author_email").isNull()).isTrue();
    }
}
