package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Import(UserBatchQueryCountIT.StatisticsConfig.class)
class UserBatchQueryCountIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;

    @Autowired
    UserRepository userRepository;

    @Autowired
    EmailWhitelistRepository whitelistRepository;

    @Autowired
    UserProfileDetailsRepository profileDetailsRepository;

    @Autowired
    Statistics statistics;

    @Autowired
    ObjectMapper objectMapper;

    @TestConfiguration
    static class StatisticsConfig {
        @Bean
        Statistics hibernateStatistics(EntityManagerFactory entityManagerFactory) {
            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            stats.setStatisticsEnabled(true);
            return stats;
        }
    }

    @Test
    void statement_count_respects_budget_across_all_request_shapes() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String reg1 = "q-reg1-" + tag + "@utn.edu.ar";
        String reg2 = "q-reg2-" + tag + "@utn.edu.ar";
        String invited = "q-inv-" + tag + "@utn.edu.ar";
        String missing1 = "q-miss1-" + tag + "@utn.edu.ar";
        String missing2 = "q-miss2-" + tag + "@utn.edu.ar";

        User u1 = saveActiveUser(reg1);
        User u2 = saveActiveUser(reg2);
        UserProfileDetails accessed = UserProfileDetails.create(u1.getId());
        accessed.recordAccess();
        profileDetailsRepository.saveAndFlush(accessed);
        whitelistRepository.saveAndFlush(
                EmailWhitelist.createForOrganization(TUP_ID, invited, Role.STUDENT, u2.getId()));

        // 1. Empty list -> 0 statements
        statistics.clear();
        HttpResponse<String> emptyRes = postEmails(List.of());
        assertThat(emptyRes.statusCode()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).isZero();

        // 2. All INVALID -> 0 statements
        statistics.clear();
        HttpResponse<String> invalidRes = postEmails(List.of("", "  bad@utn.edu.ar", "not-an-email"));
        assertThat(invalidRes.statusCode()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).isZero();

        // 3. Registered-only -> at most 2 statements (users + login_history, whitelist skipped)
        statistics.clear();
        HttpResponse<String> registeredOnlyRes = postEmails(List.of(reg1, reg2));
        assertThat(registeredOnlyRes.statusCode()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2L);

        // 4. All unknown -> 2 statements (users + whitelist, login_history skipped)
        statistics.clear();
        HttpResponse<String> unknownOnlyRes = postEmails(List.of(missing1, missing2));
        assertThat(unknownOnlyRes.statusCode()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2L);

        // 5. Mixed (registered + invited + unknown + invalid) -> at most 3 statements
        statistics.clear();
        HttpResponse<String> mixedRes = postEmails(List.of(reg1, reg2, invited, missing1, "bad-email"));
        assertThat(mixedRes.statusCode()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3L);
    }

    private User saveActiveUser(String email) {
        User user = User.createForOrganization(
                TUP_ID,
                "Query",
                "User",
                email,
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3",
                Role.STUDENT,
                "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return userRepository.saveAndFlush(user);
    }

    private HttpResponse<String> postEmails(List<String> emails) throws IOException, InterruptedException {
        String body = objectMapper.writeValueAsString(Map.of("emails", emails));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/users/by-emails"))
                .header("Content-Type", "application/json")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "course-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.roster.read")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
