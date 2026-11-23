package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * P-D acceptance for the per-token budgets: exceeding one answers 429 with a
 * {@code Retry-After} header, and the budget lives next to the token, so it
 * does not reset by changing anything else. The windows are shortened here so
 * the test can reach the limit.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "users.invitations.rate.peek-max=2",
        "users.invitations.rate.peek-window=PT1H",
        "users.invitations.rate.verify-otp-max=2",
        "users.invitations.rate.verify-otp-window=PT1H",
        "users.invitations.rate.redeem-max=2",
        "users.invitations.rate.redeem-window=PT1H"})
class InvitationRateLimitIT extends AbstractIntegrationTest {

    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String BASE = "/api/users/public/invitations";

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @MockitoBean CourseRosterClient roster;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void the_third_peek_of_one_token_is_429_with_retry_after() throws Exception {
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), uniqueEmail("rate-peek"), UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        String body = "{\"token\":\"" + token + "\",\"organization_slug\":\"tup\"}";

        assertThat(post(BASE + "/peek", body).statusCode()).isEqualTo(200);
        assertThat(post(BASE + "/peek", body).statusCode()).isEqualTo(200);

        HttpResponse<String> limited = post(BASE + "/peek", body);

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.body()).contains("/errors/too-many-attempts");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void the_third_redeem_of_one_token_is_429_with_retry_after() throws Exception {
        String email = uniqueEmail("rate-redeem");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(),
                InvitationKind.EXISTING, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        when(roster.checkScoped("WRONG", email, tup().getId()))
                .thenReturn(new CourseRosterCheck(RosterMembership.NOT_MEMBER, tup().getId(), null));
        String body = "{\"token\":\"" + token + "\",\"invitation_code\":\"WRONG\","
                + "\"organization_slug\":\"tup\"}";

        assertThat(post(BASE + "/redeem", body).statusCode()).isEqualTo(400);
        assertThat(post(BASE + "/redeem", body).statusCode()).isEqualTo(400);
        assertThat(tokens.peek(token)).isPresent();

        HttpResponse<String> limited = post(BASE + "/redeem", body);

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.body()).contains("/errors/too-many-attempts");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void the_third_otp_verification_of_one_token_is_429_with_retry_after() throws Exception {
        String token = tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), uniqueEmail("rate-verify-otp"), UUID.randomUUID(),
                InvitationKind.NEW, "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
        String body = "{\"token\":\"" + token + "\",\"code\":\"000000\","
                + "\"organization_slug\":\"tup\"}";

        assertThat(post(BASE + "/verify-otp", body).statusCode()).isEqualTo(404);
        assertThat(post(BASE + "/verify-otp", body).statusCode()).isEqualTo(404);

        HttpResponse<String> limited = post(BASE + "/verify-otp", body);

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.body()).contains("/errors/too-many-attempts");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }
}
