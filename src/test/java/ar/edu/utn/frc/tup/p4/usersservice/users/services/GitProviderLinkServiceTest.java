package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.GitProviderLinkProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitAuthorResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClientRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GitProviderLinkServiceTest {

    @Mock GitProviderLinkRepository links;
    @Mock UserRepository users;
    @Mock AccountEventPublisher events;
    @Mock OrganizationRepository organizations;

    User user;
    Organization organization;

    @BeforeEach
    void setUp() {
        organization = Organization.create("test-" + UUID.randomUUID().toString().substring(0, 8), "Test organization");
        // A new organization starts without the requirement; these cases cover one that requires a link.
        organization.setGitLinkRequired(true);
        user = User.createForOrganization(organization.getId(), "Ana", "P",
                "ana-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        lenient().when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
    }

    private UUID id() { return user.getId(); }

    /** Stands in for a registered adapter so the flag alone drives these cases. */
    private static final GitProviderClient GITHUB_ADAPTER = new GitProviderClient() {
        @Override public GitProvider provider() { return GitProvider.GITHUB; }
        @Override public URI authorizationUrl(String state) { return URI.create("https://github.test/" + state); }
        @Override public GitProviderIdentity exchange(String code) { return new GitProviderIdentity("1", "octocat"); }
    };

    private static final GitProviderClient GITLAB_ADAPTER = new GitProviderClient() {
        @Override public GitProvider provider() { return GitProvider.GITLAB; }
        @Override public URI authorizationUrl(String state) { return URI.create("https://gitlab.test/" + state); }
        @Override public GitProviderIdentity exchange(String code) {
            return new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar");
        }
    };

    /** A service whose registry holds exactly these adapters. */
    private GitProviderLinkService serviceWith(boolean requireEmailMatch, GitProviderClient... adapters) {
        return new GitProviderLinkService(links, users, new GitProviderClientRegistry(List.of(adapters)),
                events, TOPICS, new GitProviderLinkProperties(requireEmailMatch), organizations);
    }

    private static final KafkaTopicsProperties TOPICS =
            new KafkaTopicsProperties("users.events", "notifications.events", "identity.audit.events", "courses.events");

    private GitProviderLinkService service(boolean githubEnabled) {
        return service(githubEnabled, false);
    }

    /** An enabled provider registers its adapter; a disabled one leaves the registry empty. */
    private GitProviderLinkService service(boolean githubEnabled, boolean requireEmailMatch) {
        List<GitProviderClient> adapters = githubEnabled ? List.of(GITHUB_ADAPTER) : List.of();
        return new GitProviderLinkService(links, users, new GitProviderClientRegistry(adapters),
                events, TOPICS, new GitProviderLinkProperties(requireEmailMatch), organizations);
    }

    /** Nothing registered: no provider can produce a link, so the tour alone closes onboarding. */
    private GitProviderLinkService serviceWithoutAdapter() {
        return service(false);
    }

    private void stubActiveUser() {
        when(users.findByIdAndDeletedAtIsNull(id())).thenReturn(Optional.of(user));
    }

    @Test
    void link_inserts_mirrors_username_and_closes_onboarding_when_ready() {
        stubActiveUser();
        user.completeOnboarding(true);
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());
        when(links.findByUserIdAndDeletedAtIsNull(id()))
                .thenReturn(List.of(GitProviderLink.create(id(), GitProvider.GITHUB, "42", "octocat")));

        service(true).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat", "author@example.test"));

        ArgumentCaptor<GitProviderLink> captor = ArgumentCaptor.forClass(GitProviderLink.class);
        verify(links).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getExternalUserId()).isEqualTo("42");
        assertThat(captor.getValue().getUsername()).isEqualTo("octocat");
        assertThat(captor.getValue().getAuthorEmail()).isEqualTo("author@example.test");
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        assertThat(user.isFirstLogin()).isFalse();
        verify(users).save(user);
    }

    @Test
    void link_fails_when_already_linked() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.of(GitProviderLink.create(id(), GitProvider.GITHUB, "1", "x")));

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("2", "y", "y@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ALREADY_LINKED));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void link_fails_when_external_account_is_taken() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.of(GitProviderLink.create(UUID.randomUUID(), GitProvider.GITHUB, "42", "x")));

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("42", "octocat", "author@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ACCOUNT_TAKEN));
    }

    @Test
    void a_taken_provider_account_wins_over_a_mismatched_email() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.of(GitProviderLink.create(UUID.randomUUID(), GitProvider.GITHUB, "42", "x")));

        assertThatThrownBy(() -> service(true, true).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat", "someone-else@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ACCOUNT_TAKEN));
    }

    @Test
    void a_matching_github_email_links_despite_case_and_padding() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());

        service(true, true).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat",
                        "  " + user.getEmail().toUpperCase(Locale.ROOT) + " "));

        verify(links).saveAndFlush(any());
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
    }

    @Test
    void a_mismatched_github_email_is_refused_with_masked_addresses() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true, true).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat", "roberto@frc.utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getType()).isEqualTo(ErrorTypes.GITHUB_EMAIL_MISMATCH);
                    assertThat(api.getExtras())
                            .containsEntry("provider", "GITHUB")
                            .containsEntry("provider_username", "octocat")
                            .containsEntry("provider_email", "r***@frc.utn.edu.ar")
                            .containsEntry("account_email", "a***@utn.edu.ar")
                            .doesNotContainValue("roberto@frc.utn.edu.ar");
                });
        verify(links, never()).saveAndFlush(any());
        assertThat(user.getGithubUsername()).isNull();
    }

    @Test
    void the_email_rule_does_not_apply_to_non_student_accounts() {
        user = User.create("Pro", "Fesor", "profe-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.PROFESSOR, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());

        service(true, true).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat", "personal@example.test"));

        verify(links).saveAndFlush(any());
    }

    @Test
    void the_email_rule_can_be_disabled_by_property() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());

        service(true, false).link(id(), GitProvider.GITHUB,
                new GitProviderIdentity("42", "octocat", "personal@example.test"));

        verify(links).saveAndFlush(any());
    }

    @Test
    void a_bitbucket_email_that_differs_from_the_account_is_refused() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.BITBUCKET))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.BITBUCKET, "{uuid}"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true, true).link(id(), GitProvider.BITBUCKET,
                new GitProviderIdentity("{uuid}", "nick", "personal@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getType()).isEqualTo(ErrorTypes.GITHUB_EMAIL_MISMATCH);
                    assertThat(api.getExtras())
                            .containsEntry("provider", "BITBUCKET")
                            .containsEntry("provider_username", "nick")
                            .doesNotContainValue("personal@example.test");
                });
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void a_matching_bitbucket_email_links_despite_case_and_padding() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.BITBUCKET))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.BITBUCKET, "{uuid}"))
                .thenReturn(Optional.empty());

        serviceWith(true, GITHUB_ADAPTER).link(id(), GitProvider.BITBUCKET,
                new GitProviderIdentity("{uuid}", "nick", "  " + user.getEmail().toUpperCase() + " "));

        verify(links).saveAndFlush(any());
    }

    @Test
    void unlink_marks_deleted_clears_mirror_and_does_not_touch_first_login() {
        stubActiveUser();
        user.completeOnboarding(true);
        user.clearFirstLogin();
        user.mirrorGithubUsername("octocat");
        GitProviderLink link = GitProviderLink.create(id(), GitProvider.GITHUB, "42", "octocat");
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.of(link));

        service(true).unlink(id(), GitProvider.GITHUB);

        assertThat(link.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isNull();
        assertThat(user.isFirstLogin()).isFalse();
        verify(links).save(link);
        verify(users).save(user);
    }

    @Test
    void unlink_without_active_link_is_provider_not_linked() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(false).unlink(id(), GitProvider.GITHUB))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_NOT_LINKED));
    }

    @Test
    void closeOnboardingIfReady_covers_DEC_GL_14_table() {
        // PATCH tour, a provider is available, no link → first_login stays true
        user.completeOnboarding(true);
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of());
        service(true).closeOnboardingIfReady(user);
        assertThat(user.isFirstLogin()).isTrue();

        // callback OK, tour already done → first_login false
        when(links.findByUserIdAndDeletedAtIsNull(id()))
                .thenReturn(List.of(GitProviderLink.create(id(), GitProvider.GITHUB, "42", "octocat")));
        service(true).closeOnboardingIfReady(user);
        assertThat(user.isFirstLogin()).isFalse();

        // callback OK, tour not done → first_login stays true
        User noTour = User.create("B", "Q", "b-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        noTour.forceStatusForTest(AccountStatus.ACTIVE);
        service(true).closeOnboardingIfReady(noTour);
        assertThat(noTour.isFirstLogin()).isTrue();

        // PATCH tour, GitHub disabled → first_login false (escape)
        User escape = User.create("C", "R", "c-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        escape.forceStatusForTest(AccountStatus.ACTIVE);
        escape.completeOnboarding(true);
        service(false).closeOnboardingIfReady(escape);
        assertThat(escape.isFirstLogin()).isFalse();
    }

    @Test
    void unlinkAllActive_releases_links_even_when_account_is_not_ACTIVE() {
        when(users.findByIdAndDeletedAtIsNull(id())).thenReturn(Optional.of(user));
        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        user.mirrorGithubUsername("octocat");
        GitProviderLink link = GitProviderLink.create(id(), GitProvider.GITHUB, "42", "octocat");
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(link));

        service(false).unlinkAllActive(id());

        assertThat(link.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isNull();
        verify(links).saveAll(List.of(link));
        verify(users).save(user);
    }

    @Test
    void listActive_maps_views() {
        stubActiveUser();
        GitProviderLink link = GitProviderLink.create(id(), GitProvider.GITHUB, "42", "octocat");
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(link));

        assertThat(service(false).listActive(id()))
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.provider()).isEqualTo(GitProvider.GITHUB);
                    assertThat(v.username()).isEqualTo("octocat");
                    assertThat(v.linkedAt()).isEqualTo(link.getCreatedAt());
                });
    }

    @Test
    void enabled_without_a_registered_adapter_still_closes_onboarding() {
        User ready = User.create("Ada", "L", "ready@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        ready.forceStatusForTest(AccountStatus.ACTIVE);
        ready.completeOnboarding(true);

        serviceWithoutAdapter().closeOnboardingIfReady(ready);

        assertThat(ready.isFirstLogin()).isFalse();
    }

    @Test
    void the_link_requirement_is_read_from_each_organization() {
        Organization organizationA = Organization.create("org-a", "Organization A");
        Organization organizationB = Organization.create("org-b", "Organization B");
        organizationA.setGitLinkRequired(true);
        organizationB.setGitLinkRequired(false);
        when(organizations.findById(organizationA.getId())).thenReturn(Optional.of(organizationA));
        when(organizations.findById(organizationB.getId())).thenReturn(Optional.of(organizationB));
        GitProviderLinkService service = service(true);

        assertThat(service.isLinkRequired(organizationA.getId())).isTrue();
        assertThat(service.isLinkRequired(organizationB.getId())).isFalse();

        organizationA.setGitLinkRequired(false);
        assertThat(service.isLinkRequired(organizationA.getId())).isFalse();
    }

    @Test
    void an_optional_link_closes_onboarding_with_the_tour_alone_and_publishes_once() {
        organization.setGitLinkRequired(false);
        user.completeOnboarding(true);
        GitProviderLinkService service = service(true);

        service.closeOnboardingIfReady(user);
        service.closeOnboardingIfReady(user);

        assertThat(user.isFirstLogin()).isFalse();
        verify(events, times(1)).publish(any(), any(), eq("PROFILE_COMPLETED"), anyInt(), any(), any(), any());
    }

    @Test
    void a_required_organization_link_keeps_a_linkless_student_pending() {
        Organization organization = Organization.create("link-required", "Link required");
        organization.setGitLinkRequired(true);
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        User scopedUser = User.createForOrganization(organization.getId(), "Ana", "P",
                "required-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        scopedUser.forceStatusForTest(AccountStatus.ACTIVE);
        scopedUser.completeOnboarding(true);
        when(links.findByUserIdAndDeletedAtIsNull(scopedUser.getId())).thenReturn(List.of());

        service(true).closeOnboardingIfReady(scopedUser);

        assertThat(scopedUser.isFirstLogin()).isTrue();
        verify(events, never()).publish(any(), any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void a_lost_insert_race_reports_the_link_conflict_not_duplicate_email() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());
        when(links.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException(
                "Duplicate entry for key 'uq_git_link_active_provider_account'"));

        assertThatThrownBy(() -> service(true).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("42", "octocat", "author@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ACCOUNT_TAKEN));
    }

    @Test
    void link_fails_when_provider_username_is_invalid() {
        stubActiveUser();

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("42", "-invalid", "author@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
        verify(links, never()).saveAndFlush(any());
        assertThat(user.getGithubUsername()).isNull();
    }

    @Test
    void a_lost_race_on_the_user_index_reports_provider_already_linked() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(), GitProvider.GITHUB, "42"))
                .thenReturn(Optional.empty());
        when(links.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException(
                "Duplicate entry for key 'uq_git_link_active_user_provider'"));

        assertThatThrownBy(() -> service(true).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("42", "octocat", "author@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ALREADY_LINKED));
    }

    @Test
    void bitbucket_link_stores_the_email_and_does_not_touch_github_username() {
        stubActiveUser();
        user.completeOnboarding(true);
        user.mirrorGithubUsername("octocat");
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.BITBUCKET))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(user.getOrganizationId(),
                GitProvider.BITBUCKET, "{uuid}")).thenReturn(Optional.empty());
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(
                GitProviderLink.create(id(), GitProvider.BITBUCKET, "{uuid}", "a.b_c", "ada@utn.edu.ar")));

        service(true).link(id(), GitProvider.BITBUCKET,
                new GitProviderIdentity("{uuid}", "a.b_c", "ada@utn.edu.ar"));

        ArgumentCaptor<GitProviderLink> captor = ArgumentCaptor.forClass(GitProviderLink.class);
        verify(links).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getAuthorEmail()).isEqualTo("ada@utn.edu.ar");
        assertThat(captor.getValue().getUsername()).isEqualTo("a.b_c");
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        assertThat(user.isFirstLogin()).isFalse();
    }

    @Test
    void github_link_requires_author_email_before_creating_any_link() {
        stubActiveUser();

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.GITHUB, new GitProviderIdentity("42", "octocat")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.GITHUB_EMAIL_UNAVAILABLE));
        verify(links, never()).saveAndFlush(any());
        assertThat(user.getGithubUsername()).isNull();
    }

    @Test
    void git_author_reads_only_an_active_github_link() {
        stubActiveUser();
        when(links.findFirstByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.of(GitProviderLink.create(
                        id(), GitProvider.GITHUB, "42", "octocat", "author@example.test")));

        GitAuthorResponse response = service(false).gitAuthor(id());

        assertThat(response).isEqualTo(new GitAuthorResponse(
                id().toString(), "octocat", "author@example.test"));
    }

    @Test
    void git_author_without_a_github_link_returns_null_author_fields() {
        stubActiveUser();
        when(links.findFirstByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());

        assertThat(service(false).gitAuthor(id()))
                .isEqualTo(new GitAuthorResponse(id().toString(), null, null));
    }

    @Test
    void bitbucket_link_without_a_confirmed_email_does_not_create_the_link() {
        stubActiveUser();

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.BITBUCKET, new GitProviderIdentity("{uuid}", "nick", "  ")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
        verify(links, never()).saveAndFlush(any());
        assertThat(user.getGithubUsername()).isNull();
    }

    @Test
    void bitbucket_link_with_a_username_past_the_column_does_not_create_the_link() {
        stubActiveUser();
        String tooLong = "n".repeat(101);

        assertThatThrownBy(() -> service(false).link(
                id(), GitProvider.BITBUCKET, new GitProviderIdentity("{uuid}", tooLong, "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void unlink_bitbucket_does_not_clear_github_username_or_reopen_onboarding() {
        stubActiveUser();
        user.completeOnboarding(true);
        user.clearFirstLogin();
        user.mirrorGithubUsername("octocat");
        GitProviderLink link = GitProviderLink.create(
                id(), GitProvider.BITBUCKET, "{uuid}", "nick", "ada@utn.edu.ar");
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.BITBUCKET))
                .thenReturn(Optional.of(link));

        service(true).unlink(id(), GitProvider.BITBUCKET);

        assertThat(link.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        assertThat(user.isFirstLogin()).isFalse();
        verify(users, never()).save(user);
    }

    @Test
    void unlink_all_clears_github_username_only_when_a_github_link_is_released() {
        when(users.findByIdAndDeletedAtIsNull(id())).thenReturn(Optional.of(user));
        user.mirrorGithubUsername("octocat");
        GitProviderLink bitbucket = GitProviderLink.create(
                id(), GitProvider.BITBUCKET, "{uuid}", "nick", "ada@utn.edu.ar");
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(bitbucket));

        service(false).unlinkAllActive(id());

        assertThat(bitbucket.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        verify(users, never()).save(user);
    }

    @Test
    void gitlab_link_stores_the_email_and_does_not_touch_github_username() {
        stubActiveUser();
        user.completeOnboarding(true);
        user.mirrorGithubUsername("octocat");
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(
                GitProviderLink.create(id(), GitProvider.GITLAB, "4242", "ada", "ada@utn.edu.ar")));

        serviceWith(false, GITLAB_ADAPTER).link(id(), GitProvider.GITLAB,
                new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar"));

        ArgumentCaptor<GitProviderLink> captor = ArgumentCaptor.forClass(GitProviderLink.class);
        verify(links).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getProvider()).isEqualTo(GitProvider.GITLAB);
        assertThat(captor.getValue().getExternalUserId()).isEqualTo("4242");
        assertThat(captor.getValue().getUsername()).isEqualTo("ada");
        assertThat(captor.getValue().getAuthorEmail()).isEqualTo("ada@utn.edu.ar");
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        assertThat(user.isFirstLogin()).isFalse();
    }

    @Test
    void a_gitlab_email_that_differs_from_the_account_is_refused() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceWith(true, GITLAB_ADAPTER).link(id(), GitProvider.GITLAB,
                new GitProviderIdentity("4242", "ada", "personal@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getType()).isEqualTo(ErrorTypes.GITHUB_EMAIL_MISMATCH);
                    assertThat(api.getExtras())
                            .containsEntry("provider", "GITLAB")
                            .containsEntry("provider_username", "ada")
                            .doesNotContainValue("personal@example.test");
                });
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void a_matching_gitlab_email_links_despite_case_and_padding() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());

        serviceWith(true, GITLAB_ADAPTER).link(id(), GitProvider.GITLAB,
                new GitProviderIdentity("4242", "ada", "  " + user.getEmail().toUpperCase() + " "));

        verify(links).saveAndFlush(any());
    }

    @Test
    void gitlab_link_fails_when_already_linked() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.of(GitProviderLink.create(id(), GitProvider.GITLAB, "1", "x", "x@example.test")));

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ALREADY_LINKED));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void gitlab_link_fails_when_the_gitlab_account_is_taken() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.of(GitProviderLink.create(
                        UUID.randomUUID(), GitProvider.GITLAB, "4242", "x", "x@example.test")));

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ACCOUNT_TAKEN));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void the_same_external_id_under_another_provider_is_not_a_conflict() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        // The lookup is per provider: a GitHub account with id 4242 does not block GitLab 4242.
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());

        serviceWith(false, GITLAB_ADAPTER).link(id(), GitProvider.GITLAB,
                new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar"));

        verify(links).saveAndFlush(any());
        verify(links, never()).findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITHUB, "4242");
    }

    @Test
    void gitlab_link_requires_an_author_email_before_creating_any_link() {
        stubActiveUser();

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", "ada", "  ")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void gitlab_link_requires_an_external_id_and_a_username() {
        stubActiveUser();

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity(" ", "ada", "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", null, "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class);
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void gitlab_link_rejects_a_username_that_does_not_fit_the_column() {
        stubActiveUser();
        String tooLong = "u".repeat(101);

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", tooLong, "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_INVALID_IDENTITY));
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void a_lost_insert_race_on_a_gitlab_link_reports_the_link_conflict() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());
        when(links.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException(
                "Duplicate entry for key 'uq_git_link_active_provider_account'"));

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).link(
                id(), GitProvider.GITLAB, new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_ACCOUNT_TAKEN));
    }

    @Test
    void unlink_gitlab_does_not_clear_github_username_or_reopen_onboarding() {
        stubActiveUser();
        user.completeOnboarding(true);
        user.clearFirstLogin();
        user.mirrorGithubUsername("octocat");
        GitProviderLink link = GitProviderLink.create(
                id(), GitProvider.GITLAB, "4242", "ada", "ada@utn.edu.ar");
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.of(link));

        serviceWith(false, GITLAB_ADAPTER).unlink(id(), GitProvider.GITLAB);

        assertThat(link.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        assertThat(user.isFirstLogin()).isFalse();
        verify(links).save(link);
        verify(users, never()).save(user);
    }

    @Test
    void unlink_without_an_active_gitlab_link_is_provider_not_linked() {
        stubActiveUser();
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceWith(false, GITLAB_ADAPTER).unlink(id(), GitProvider.GITLAB))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.PROVIDER_NOT_LINKED));
    }

    @Test
    void unlink_all_keeps_github_username_when_only_a_gitlab_link_is_released() {
        when(users.findByIdAndDeletedAtIsNull(id())).thenReturn(Optional.of(user));
        user.mirrorGithubUsername("octocat");
        GitProviderLink gitlab = GitProviderLink.create(
                id(), GitProvider.GITLAB, "4242", "ada", "ada@utn.edu.ar");
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(gitlab));

        serviceWith(false, GITLAB_ADAPTER).unlinkAllActive(id());

        assertThat(gitlab.getDeletedAt()).isNotNull();
        assertThat(user.getGithubUsername()).isEqualTo("octocat");
        verify(links).saveAll(List.of(gitlab));
        verify(users, never()).save(user);
    }

    @Test
    void onboarding_closes_with_a_gitlab_link_when_gitlab_is_the_only_adapter() {
        stubActiveUser();
        user.completeOnboarding(true);
        when(links.findByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITLAB))
                .thenReturn(Optional.empty());
        when(links.findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
                user.getOrganizationId(), GitProvider.GITLAB, "4242"))
                .thenReturn(Optional.empty());
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(
                GitProviderLink.create(id(), GitProvider.GITLAB, "4242", "ada", "ada@utn.edu.ar")));

        serviceWith(false, GITLAB_ADAPTER).link(id(), GitProvider.GITLAB,
                new GitProviderIdentity("4242", "ada", "ada@utn.edu.ar"));

        assertThat(user.isFirstLogin()).isFalse();
    }

    @Test
    void onboarding_stays_open_without_a_link_when_gitlab_is_the_only_adapter() {
        user.completeOnboarding(true);
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of());

        serviceWith(false, GITLAB_ADAPTER).closeOnboardingIfReady(user);

        assertThat(user.isFirstLogin()).isTrue();
    }

    @Test
    void list_active_maps_a_gitlab_link() {
        stubActiveUser();
        GitProviderLink link = GitProviderLink.create(
                id(), GitProvider.GITLAB, "4242", "ada", "ada@utn.edu.ar");
        when(links.findByUserIdAndDeletedAtIsNull(id())).thenReturn(List.of(link));

        assertThat(serviceWith(false, GITLAB_ADAPTER).listActive(id()))
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.provider()).isEqualTo(GitProvider.GITLAB);
                    assertThat(v.username()).isEqualTo("ada");
                });
    }

    @Test
    void git_author_ignores_a_gitlab_link() {
        stubActiveUser();
        when(links.findFirstByUserIdAndProviderAndDeletedAtIsNull(id(), GitProvider.GITHUB))
                .thenReturn(Optional.empty());

        GitAuthorResponse author = serviceWith(false, GITLAB_ADAPTER).gitAuthor(id());

        assertThat(author).isEqualTo(new GitAuthorResponse(id().toString(), null, null));
    }
}
