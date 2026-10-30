package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The retired platform-wide git-link route must not remain exposed. */
class PlatformSettingsControllerIT extends AbstractIntegrationTest {
    private static final String RETIRED_PATH = "/api/users/admin/settings/git-link";

    @LocalServerPort int port;
    @Autowired ObjectMapper json;

    @Test
    void the_global_git_link_endpoint_is_removed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, UUID.randomUUID().toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN")
                .uri(URI.create("http://localhost:" + port + RETIRED_PATH))
                .GET().build();

        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json.readTree(response.body()).path("type").asText()).endsWith("route-not-found");
    }
}
