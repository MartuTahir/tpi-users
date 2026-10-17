package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #159: a REAL MySQL uniqueness violation keeps the legacy
 * {@code duplicate-email} type whatever index fired, and only the {@code code}
 * tells the indexes apart.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(UniquenessErrorContractIT.Collide.class)
class UniquenessErrorContractIT extends AbstractIntegrationTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DETAIL = "The operation violates a uniqueness constraint.";
    private static final String HASH = "$2a$12$h";

    @LocalServerPort int port;

    /** Routes that insert the same unique value twice through the real repositories. */
    @RestController
    static class Collide {
        @Autowired UserRepository users;
        @Autowired EmailWhitelistRepository whitelist;

        @GetMapping("/api/users/public/test-collide/{kind}")
        String collide(@PathVariable String kind) {
            String suffix = UUID.randomUUID().toString();
            if ("whitelist".equals(kind)) {
                String email = "wl-" + suffix + "@utn.edu.ar";
                whitelist.saveAndFlush(EmailWhitelist.create(email, Role.STUDENT, UUID.randomUUID()));
                whitelist.saveAndFlush(EmailWhitelist.create(email, Role.STUDENT, UUID.randomUUID()));
            } else if ("email".equals(kind)) {
                String email = "dup-" + suffix + "@utn.edu.ar";
                users.saveAndFlush(User.create("A", "A", email, HASH, Role.STUDENT, "v1"));
                users.saveAndFlush(User.create("B", "B", email, HASH, Role.STUDENT, "v1"));
            } else {
                String legajo = "L" + suffix.substring(0, 12);
                User first = User.create("A", "A", "l1-" + suffix + "@utn.edu.ar", HASH, Role.STUDENT, "v1");
                first.setLegajo(legajo);
                users.saveAndFlush(first);
                User second = User.create("B", "B", "l2-" + suffix + "@utn.edu.ar", HASH, Role.STUDENT, "v1");
                second.setLegajo(legajo);
                users.saveAndFlush(second);
            }
            return "unreachable";
        }
    }

    private JsonNode collide(String kind) throws IOException, InterruptedException {
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/public/test-collide/" + kind))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL.toString());
        assertThat(body.get("detail").asText()).isEqualTo(DETAIL);
        assertThat(response.body()).doesNotContain("uq_");
        return body;
    }

    @Test
    void the_users_email_index_is_duplicate_email() throws Exception {
        assertThat(collide("email").get("code").asText()).isEqualTo("USERS_DUPLICATE_EMAIL");
    }

    @Test
    void the_whitelist_email_index_is_duplicate_email() throws Exception {
        assertThat(collide("whitelist").get("code").asText()).isEqualTo("USERS_DUPLICATE_EMAIL");
    }

    @Test
    void the_legajo_index_keeps_the_legacy_type_with_its_own_code() throws Exception {
        assertThat(collide("legajo").get("code").asText()).isEqualTo("USERS_DUPLICATE_LEGAJO");
    }
}
