package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GitProviderLinkService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * HU 9762: with a provider available, an ADMIN decides whether the link is
 * needed to finish onboarding. Credentials are set as well as the flag because
 * the requirement only applies while an adapter is registered.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OnboardingGitLinkOptionalIT extends AbstractIntegrationTest {

    @DynamicPropertySource
    static void enableGithub(DynamicPropertyRegistry registry) {
        registry.add("users.git-providers.github.enabled", () -> "true");
        registry.add("users.git-providers.github.client-id", () -> "cid-test");
        registry.add("users.git-providers.github.client-secret", () -> "secret-test");
        registry.add("users.git-providers.github.redirect-uri", () -> "http://front/vinculacion/callback");
    }

    @LocalServerPort int port;
    @Autowired UserService users;
    @Autowired UserRepository repo;
    @Autowired GitProviderLinkService gitLinks;
    @Autowired OrganizationRepository organizations;
    @Autowired ObjectMapper json;

    private Organization organization(boolean linkRequired) {
        Organization organization = Organization.create("onb-" + UUID.randomUUID().toString().substring(0, 8),
                "Onboarding organization");
        organization.setGitLinkRequired(linkRequired);
        return organizations.saveAndFlush(organization);
    }

    private User activeStudent(Organization organization) {
        User user = User.createForOrganization(organization.getId(), "Ana", "P",
                "onb-opt-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    private GitProviderIdentity identityOf(User u) {
        return new GitProviderIdentity("ext-" + UUID.randomUUID(), "octocat", u.getEmail());
    }

    @Test
    void a_required_link_keeps_onboarding_pending_and_says_so_on_me() {
        User u = activeStudent(organization(true));

        users.completeOnboarding(u.getId(), true);

        var me = users.me(u.getId());
        assertThat(me.firstLogin()).isTrue();
        assertThat(me.gitLinkRequired()).isTrue();
    }

    @Test
    void an_optional_link_lets_the_student_finish_with_the_tour_alone() {
        User u = activeStudent(organization(false));

        users.completeOnboarding(u.getId(), true);

        var me = users.me(u.getId());
        assertThat(me.firstLogin()).isFalse();
        assertThat(me.githubUsername()).isNull();
        assertThat(me.gitLinkRequired()).isFalse();
        assertThat(countOutboxEvents(u.getId(), "PROFILE_COMPLETED")).isEqualTo(1);
    }

    @Test
    void a_student_stuck_before_the_change_is_released_on_the_next_me_exactly_once() {
        Organization organization = organization(true);
        User u = activeStudent(organization);
        users.completeOnboarding(u.getId(), true);
        assertThat(users.me(u.getId()).firstLogin()).isTrue();

        organization.setGitLinkRequired(false);
        organizations.save(organization);

        users.releaseOnboardingIfReady(u.getId(), () -> users.gitLinkRequired(u.getOrganizationId()));
        assertThat(users.me(u.getId()).firstLogin()).isFalse();
        users.releaseOnboardingIfReady(u.getId(), () -> users.gitLinkRequired(u.getOrganizationId()));
        users.completeOnboarding(u.getId(), true);
        assertThat(countOutboxEvents(u.getId(), "PROFILE_COMPLETED")).isEqualTo(1);
    }

    @Test
    void a_student_who_has_not_done_the_tour_is_not_released_by_the_change() {
        User u = activeStudent(organization(false));

        users.releaseOnboardingIfReady(u.getId(), () -> users.gitLinkRequired(u.getOrganizationId()));

        assertThat(users.me(u.getId()).firstLogin()).isTrue();
        assertThat(countOutboxEvents(u.getId(), "PROFILE_COMPLETED")).isZero();
    }

    @Test
    void turning_the_requirement_back_on_does_not_reopen_a_finished_onboarding() {
        Organization organization = organization(false);
        User u = activeStudent(organization);
        users.completeOnboarding(u.getId(), true);

        organization.setGitLinkRequired(true);
        organizations.save(organization);

        assertThat(users.me(u.getId()).firstLogin()).isFalse();
    }

    @Test
    void a_student_who_skipped_the_link_can_link_later_from_the_profile() {
        User u = activeStudent(organization(false));
        users.completeOnboarding(u.getId(), true);

        gitLinks.link(u.getId(), GitProvider.GITHUB, identityOf(u));

        var me = users.me(u.getId());
        assertThat(me.githubUsername()).isEqualTo("octocat");
        assertThat(me.firstLogin()).isFalse();
        gitLinks.unlink(u.getId(), GitProvider.GITHUB);
        assertThat(users.me(u.getId()).firstLogin()).isFalse();
        assertThat(countOutboxEvents(u.getId(), "PROFILE_COMPLETED")).isEqualTo(1);
    }

    @Test
    void me_is_reachable_while_onboarding_is_pending_and_releases_the_student() throws Exception {
        Organization organization = organization(true);
        User u = activeStudent(organization);
        users.completeOnboarding(u.getId(), true);
        organization.setGitLinkRequired(false);
        organizations.save(organization);

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, u.getId().toString())
                        .header(IdentityHeaders.USER_ROLES, "STUDENT")
                        .header(IdentityHeaders.ORGANIZATION_ID, u.getOrganizationId().toString())
                        .uri(URI.create("http://localhost:" + port + "/api/users/me"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("first_login").asBoolean()).isFalse();
        assertThat(body.get("git_link_required").asBoolean()).isFalse();
    }

    @Test
    void git_link_required_on_me_is_only_for_students() {
        Organization organization = organization(true);
        User professor = User.createForOrganization(organization.getId(), "Pablo", "P",
                "onb-prof-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.PROFESSOR, "v1");
        professor.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(professor);

        assertThat(users.me(professor.getId()).gitLinkRequired()).isFalse();
        assertThat(users.me(activeStudent(organization).getId()).gitLinkRequired()).isTrue();
    }
}
