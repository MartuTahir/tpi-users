package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The e-mail match rule applies to every git provider, only to students.
 */
class GitLinkEmailPolicyTest {

    private static User student() {
        return User.create("Ana", "P", "ana-" + UUID.randomUUID() + "@frc.utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
    }

    private static GitProviderIdentity identity(String email) {
        return new GitProviderIdentity("ext-1", "nick", email);
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void a_different_email_is_refused_for_every_provider(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);

        assertThatThrownBy(() -> policy.assertMatches(student(), provider, identity("other@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.GITHUB_EMAIL_MISMATCH);
                    assertThat(api.getExtras()).containsEntry("provider", provider.name());
                });
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void the_same_email_passes_ignoring_case_and_padding(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);
        User user = student();

        assertThatCode(() -> policy.assertMatches(
                user, provider, identity("  " + user.getEmail().toUpperCase() + " ")))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void a_plus_tag_or_alias_is_not_the_same_email(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);
        User user = student();
        String tagged = user.getEmail().replace("@", "+git@");

        assertThatThrownBy(() -> policy.assertMatches(user, provider, identity(tagged)))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void a_missing_provider_email_is_refused(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);

        assertThatThrownBy(() -> policy.assertMatches(student(), provider, identity(null)))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void the_rule_can_be_switched_off_for_every_provider(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(false);

        assertThatCode(() -> policy.assertMatches(student(), provider, identity("other@example.test")))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(GitProvider.class)
    void non_student_accounts_are_exempt_for_every_provider(GitProvider provider) {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);
        User professor = User.create("Pro", "Fesor", "profe-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.PROFESSOR, "v1");

        assertThatCode(() -> policy.assertMatches(professor, provider, identity("other@example.test")))
                .doesNotThrowAnyException();
    }

    @Test
    void the_refusal_masks_both_addresses() {
        GitLinkEmailPolicy policy = new GitLinkEmailPolicy(true);
        User user = student();

        assertThatThrownBy(() -> policy.assertMatches(
                user, GitProvider.GITLAB, identity("personal@example.test")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getExtras())
                        .containsEntry("provider_email", "p***@example.test")
                        .doesNotContainValue("personal@example.test")
                        .doesNotContainValue(user.getEmail()));
    }
}
