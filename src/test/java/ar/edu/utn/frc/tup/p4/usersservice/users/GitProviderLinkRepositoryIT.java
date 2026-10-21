package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Etapa 1 criteria 1–4: uniqueness over active rows on real MySQL. */
class GitProviderLinkRepositoryIT extends AbstractIntegrationTest {

    @Autowired GitProviderLinkRepository repo;

    @Test
    void migration_applies_and_a_link_can_be_persisted() {
        UUID userId = UUID.randomUUID();
        GitProviderLink saved = repo.saveAndFlush(
                GitProviderLink.create(userId, GitProvider.GITHUB, "ext-" + userId, "octocat"));
        assertThat(repo.findById(saved.getId())).isPresent();
        assertThat(saved.getDeletedAt()).isNull();
    }

    @Test
    void two_active_links_same_provider_same_user_violate_uniqueness() {
        UUID userId = UUID.randomUUID();
        repo.saveAndFlush(GitProviderLink.create(userId, GitProvider.GITHUB, "ext-a-" + userId, "a"));
        assertThatThrownBy(() -> repo.saveAndFlush(
                GitProviderLink.create(userId, GitProvider.GITHUB, "ext-b-" + userId, "b")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void two_users_same_external_user_id_active_violate_uniqueness() {
        String externalId = "shared-" + UUID.randomUUID();
        repo.saveAndFlush(GitProviderLink.create(UUID.randomUUID(), GitProvider.GITHUB, externalId, "one"));
        assertThatThrownBy(() -> repo.saveAndFlush(
                GitProviderLink.create(UUID.randomUUID(), GitProvider.GITHUB, externalId, "two")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unlink_then_relink_same_or_different_account_does_not_violate_uniqueness() {
        UUID userId = UUID.randomUUID();
        String firstExt = "first-" + UUID.randomUUID();
        GitProviderLink first = repo.saveAndFlush(
                GitProviderLink.create(userId, GitProvider.GITHUB, firstExt, "first"));
        first.softDelete();
        repo.saveAndFlush(first);

        // Same external account again after soft-delete.
        // Capture the entity from saveAndFlush: the locked finder requires a
        // transaction (PESSIMISTIC_WRITE) and this IT must not be @Transactional.
        GitProviderLink secondActive = repo.saveAndFlush(
                GitProviderLink.create(userId, GitProvider.GITHUB, firstExt, "first"));
        secondActive.softDelete();
        repo.saveAndFlush(secondActive);

        // Different account after another soft-delete.
        repo.saveAndFlush(GitProviderLink.create(
                userId, GitProvider.GITHUB, "other-" + UUID.randomUUID(), "other"));
        assertThat(repo.findByUserIdAndDeletedAtIsNull(userId)).hasSize(1);
    }

    @Test
    void a_gitlab_link_can_be_persisted_and_does_not_collide_with_other_providers() {
        UUID userId = UUID.randomUUID();
        String externalId = "4242-" + UUID.randomUUID();
        GitProviderLink gitlab = repo.saveAndFlush(GitProviderLink.create(
                userId, GitProvider.GITLAB, externalId, "ada", "ada@utn.edu.ar"));
        // Same user, same external id, different provider: allowed (keys include the provider).
        repo.saveAndFlush(GitProviderLink.create(userId, GitProvider.GITHUB, externalId, "octocat"));

        assertThat(repo.findById(gitlab.getId())).isPresent();
        assertThat(repo.findByUserIdAndDeletedAtIsNull(userId)).hasSize(2);
        assertThat(gitlab.getDeletedAt()).isNull();
    }

    @Test
    void two_active_gitlab_links_for_the_same_user_violate_uniqueness() {
        UUID userId = UUID.randomUUID();
        repo.saveAndFlush(GitProviderLink.create(userId, GitProvider.GITLAB, "a-" + userId, "a", "a@x.test"));
        assertThatThrownBy(() -> repo.saveAndFlush(
                GitProviderLink.create(userId, GitProvider.GITLAB, "b-" + userId, "b", "b@x.test")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void two_users_with_the_same_active_gitlab_account_violate_uniqueness() {
        String externalId = "shared-" + UUID.randomUUID();
        repo.saveAndFlush(GitProviderLink.create(
                UUID.randomUUID(), GitProvider.GITLAB, externalId, "one", "one@x.test"));
        assertThatThrownBy(() -> repo.saveAndFlush(GitProviderLink.create(
                UUID.randomUUID(), GitProvider.GITLAB, externalId, "two", "two@x.test")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
