package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Unit tests for external identity boundary validation. */
class GitProviderIdentityTest {

    @Test
    void acceptsAValidGitHubIdentity() {
        GitProviderIdentity identity = new GitProviderIdentity("42", "valid-user-1");

        assertThat(identity.username()).isEqualTo("valid-user-1");
    }

    @Test
    void rejectsMalformedGitHubUsernames() {
        assertThatThrownBy(() -> new GitProviderIdentity("42", "-invalid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GitProviderIdentity("42", "invalid--user"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GitProviderIdentity("42", "invalid_user"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GitProviderIdentity("42", "a".repeat(40)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingOrOversizedProviderIdentifiers() {
        assertThatThrownBy(() -> new GitProviderIdentity(" ", "octocat"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GitProviderIdentity("1".repeat(101), "octocat"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
