package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P-D acceptance for the administrative revocation: by cohort and by
 * (cohort, e-mail), audited before Redis is touched, idempotent, ADMIN-only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvitationRevocationIT extends AbstractIntegrationTest {

    private static final String PATH = "/api/users/invitations";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired OutboxRepository outbox;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository repo;

    private UUID adminId;
    private UUID studentId;

    @BeforeEach
    void seedCallers() {
        adminId = activeAccount(Role.ADMIN);
        studentId = activeAccount(Role.STUDENT);
    }

    private UUID activeAccount(Role role) {
        User u = User.createForOrganization(TUP_ID, "Caller", "Account",
                role.name().toLowerCase() + "-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        UUID id = repo.saveAndFlush(u).getId();
        packSeeder.seed();
        initialPacks.forRole(id, role);
        return id;
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private String issue(UUID cohort, String email) {
        return tokens.issueOrReuse(new InvitationTokenSpec(cohort, email, UUID.randomUUID(), InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
    }

    private HttpResponse<String> delete(String query, UUID callerId, String roles) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + PATH + query))
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", callerId.toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header("X-User-Roles", roles)
                        .DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private long revokedAuditsFor(UUID cohort) {
        return outbox.findAll().stream()
                .filter(e -> "INVITATION_TOKEN_REVOKED".equals(e.getEventType()))
                .filter(e -> cohort.equals(e.getAggregateId()))
                .count();
    }

    @Test
    void revoking_a_cohort_kills_its_links_and_leaves_other_cohorts_alone() throws Exception {
        UUID cohort = UUID.randomUUID();
        UUID otherCohort = UUID.randomUUID();
        String first = issue(cohort, uniqueEmail("revoke-a"));
        String second = issue(cohort, uniqueEmail("revoke-b"));
        String other = issue(otherCohort, uniqueEmail("revoke-c"));
        assertThat(tokens.organizationForCohort(cohort)).contains(TUP_ID);

        HttpResponse<String> response = delete("?course_cohort_id=" + cohort, adminId, "ADMIN");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
        assertThat(tokens.peek(first)).isEmpty();
        assertThat(tokens.peek(second)).isEmpty();
        assertThat(tokens.peek(other)).isPresent();
        assertThat(revokedAuditsFor(cohort)).isEqualTo(1);

        assertThat(delete("?course_cohort_id=" + cohort, adminId, "ADMIN").statusCode()).isEqualTo(204);
        assertThat(revokedAuditsFor(cohort)).isEqualTo(2);
    }

    @Test
    void revoking_by_email_does_not_touch_the_same_email_in_another_cohort() throws Exception {
        String email = uniqueEmail("revoke-pair");
        UUID cohort = UUID.randomUUID();
        UUID otherCohort = UUID.randomUUID();
        String here = issue(cohort, email);
        String elsewhere = issue(otherCohort, email);
        String other = issue(cohort, uniqueEmail("revoke-other"));

        HttpResponse<String> response = delete(
                "?course_cohort_id=" + cohort + "&email=" + email, adminId, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(tokens.peek(here)).isEmpty();
        assertThat(tokens.peek(elsewhere)).isPresent();
        assertThat(tokens.peek(other)).isPresent();
    }

    @Test
    void a_non_admin_is_403_and_nothing_is_revoked() throws Exception {
        UUID cohort = UUID.randomUUID();
        String token = issue(cohort, uniqueEmail("revoke-forbidden"));

        HttpResponse<String> response = delete("?course_cohort_id=" + cohort, studentId, "STUDENT");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("/errors/access-denied");
        assertThat(tokens.peek(token)).isPresent();
        assertThat(revokedAuditsFor(cohort)).isZero();
    }
}
