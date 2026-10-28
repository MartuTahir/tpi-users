package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenIssue;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * P-B acceptance for {@code peek}: it reads the link without consuming it,
 * re-classifies the account and answers the same generic 404 for every
 * unusable token.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvitationPeekIT extends AbstractIntegrationTest {

    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String PEEK = "/api/users/public/invitations/peek";

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired ObjectMapper mapper;

    private InvitationTokenIssue token(String email, InvitationKind kind) {
        return tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(), kind,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID));
    }

    private HttpResponse<String> peek(String token) throws Exception {
        return peek(token, "tup");
    }

    private HttpResponse<String> peek(String token, String organizationSlug) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + PEEK))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"" + token
                                + "\",\"organization_slug\":\"" + organizationSlug + "\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private void assertCourseCohortId(JsonNode body, UUID expectedCohortId) {
        assertThat(body.path("course_cohort_id").asText()).isEqualTo(expectedCohortId.toString());
    }

    @Test
    void an_unknown_or_malformed_token_is_the_generic_404() throws Exception {
        HttpResponse<String> unknown = peek("not-a-real-token");
        HttpResponse<String> blank = HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + PEEK))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"\",\"organization_slug\":\"tup\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.body()).contains("/errors/invalid-invitation");
        assertThat(blank.statusCode()).isEqualTo(400);
    }

    @Test
    void an_unknown_address_peeks_as_NEW_and_is_not_consumed() throws Exception {
        String email = uniqueEmail("peek-new");
        InvitationTokenIssue issue = token(email, InvitationKind.NEW);

        HttpResponse<String> first = peek(issue.secret());
        HttpResponse<String> second = peek(issue.secret());

        assertThat(first.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(first.body());
        assertThat(body.get("kind").asText()).isEqualTo("NEW");
        assertThat(body.get("email").asText()).isEqualTo(email);
        assertThat(body.get("course_name").asText()).isEqualTo("Programacion IV");
        assertThat(body.get("next_step").asText()).isEqualTo("REGISTER");
        assertCourseCohortId(body, issue.state().courseCohortId());
        assertThat(second.statusCode()).isEqualTo(200);
    }

    @Test
    void the_serialized_peek_json_uses_course_cohort_id() throws Exception {
        InvitationTokenIssue issue = token(uniqueEmail("peek-json"), InvitationKind.NEW);

        HttpResponse<String> response = peek(issue.secret());

        JsonNode body = mapper.readTree(response.body());
        assertThat(body.has("course_cohort_id")).isTrue();
        assertThat(body.has("courseCohortId")).isFalse();
        assertCourseCohortId(body, issue.state().courseCohortId());
    }

    @Test
    void an_active_student_peeks_as_EXISTING_and_goes_to_REDEEM() throws Exception {
        String email = uniqueEmail("peek-active");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        InvitationTokenIssue issue = token(email, InvitationKind.EXISTING);

        HttpResponse<String> response = peek(issue.secret());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("kind").asText()).isEqualTo("EXISTING");
        assertThat(body.get("next_step").asText()).isEqualTo("REDEEM");
        assertCourseCohortId(body, issue.state().courseCohortId());
    }

    @Test
    void the_kind_is_reclassified_when_the_link_is_opened() throws Exception {
        // The batch saw the address as NEW; by the time the link is opened the
        // account exists and is PENDING_EMAIL, so the page must show OTP.
        String email = uniqueEmail("peek-resume");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        repo.saveAndFlush(u);
        InvitationTokenIssue issue = token(email, InvitationKind.NEW);

        HttpResponse<String> response = peek(issue.secret());

        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("kind").asText()).isEqualTo("RESUME");
        assertThat(body.get("next_step").asText()).isEqualTo("OTP");
        assertCourseCohortId(body, issue.state().courseCohortId());
    }

    @Test
    void a_pending_course_student_peeks_as_RESUME_and_goes_to_REDEEM() throws Exception {
        String email = uniqueEmail("peek-course");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.forceStatusForTest(AccountStatus.PENDING_COURSE);
        repo.saveAndFlush(u);
        InvitationTokenIssue issue = token(email, InvitationKind.RESUME);

        HttpResponse<String> response = peek(issue.secret());

        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("kind").asText()).isEqualTo("RESUME");
        assertThat(body.get("next_step").asText()).isEqualTo("REDEEM");
        assertCourseCohortId(body, issue.state().courseCohortId());
    }

    @Test
    void a_deactivated_account_responds_the_generic_404() throws Exception {
        String email = uniqueEmail("peek-gone");
        User u = User.createForOrganization(tup().getId(), "Ana", "Perez", email, "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);
        InvitationTokenIssue issue = token(email, InvitationKind.EXISTING);
        u.deactivate();
        repo.saveAndFlush(u);

        HttpResponse<String> response = peek(issue.secret());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("/errors/invalid-invitation");
        assertThat(tokens.peek(issue.secret())).isPresent();
    }

    @Test
    void a_consumed_token_responds_the_generic_404() throws Exception {
        String email = uniqueEmail("peek-used");
        InvitationTokenIssue issue = token(email, InvitationKind.NEW);
        tokens.consume(issue.secret());

        HttpResponse<String> response = peek(issue.secret());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("/errors/invalid-invitation");
    }

    @Test
    void a_cross_organization_first_use_is_rejected_without_mutating_the_token() throws Exception {
        Organization other = organizations.saveAndFlush(Organization.create("peek-other", "Other"));
        InvitationTokenIssue issue = token(uniqueEmail("peek-scoped"), InvitationKind.NEW);
        var stateBefore = tokens.peek(issue.secret()).orElseThrow();

        HttpResponse<String> mismatched = peek(issue.secret(), other.getSlug());
        HttpResponse<String> unknown = peek("not-a-real-token", other.getSlug());
        HttpResponse<String> accepted = peek(issue.secret());

        assertThat(mismatched.statusCode()).isEqualTo(404);
        assertThat(mismatched.body()).contains("/errors/invalid-invitation");
        assertThat(mapper.readTree(mismatched.body()).get("type"))
                .isEqualTo(mapper.readTree(unknown.body()).get("type"));
        assertThat(tokens.peek(issue.secret())).contains(stateBefore);
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(tokens.peek(issue.secret()).orElseThrow().organizationId()).isEqualTo(tup().getId());
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }
}
