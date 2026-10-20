package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Domain invariants for onboarding and the GitHub username mirror (DEC-GL-11). */
class UserTest {

    private User newUser() {
        return User.create("Ana", "P", "ana@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
    }

    @Test
    void completeOnboarding_false_is_rejected() {
        User u = newUser();

        assertThatThrownBy(() -> u.completeOnboarding(false))
                .isInstanceOf(InvalidUserDataException.class);
        assertThat(u.isGuidedTourCompleted()).isFalse();
    }

    @Test
    void completeOnboarding_true_marks_the_tour_done() {
        User u = newUser();

        u.completeOnboarding(true);

        assertThat(u.isGuidedTourCompleted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-a", "a-", "a--b", "a b", "<script>", ""})
    void mirrorGithubUsername_rejects_invalid_names(String invalid) {
        User u = newUser();

        assertThatThrownBy(() -> u.mirrorGithubUsername(invalid))
                .isInstanceOf(InvalidUserDataException.class);
        assertThat(u.getGithubUsername()).isNull();
    }

    @Test
    void mirrorGithubUsername_rejects_null() {
        User u = newUser();

        assertThatThrownBy(() -> u.mirrorGithubUsername(null))
                .isInstanceOf(InvalidUserDataException.class);
    }

    @Test
    void mirrorGithubUsername_rejects_40_characters() {
        User u = newUser();
        String tooLong = "a".repeat(40);

        assertThatThrownBy(() -> u.mirrorGithubUsername(tooLong))
                .isInstanceOf(InvalidUserDataException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"octocat", "a", "a-b"})
    void mirrorGithubUsername_accepts_valid_names(String valid) {
        User u = newUser();

        u.mirrorGithubUsername(valid);

        assertThat(u.getGithubUsername()).isEqualTo(valid);
    }

    @Test
    void mirrorGithubUsername_accepts_39_characters() {
        User u = newUser();
        String maxLength = "a".repeat(39);

        u.mirrorGithubUsername(maxLength);

        assertThat(u.getGithubUsername()).isEqualTo(maxLength);
    }

    @Test
    void revokeTerms_alsoClearsAPendingPreAcceptance() {
        User u = newUser();
        u.preAcceptTerms("v2.0.0");

        u.revokeTerms();

        assertThat(u.getAcceptedTermsVersion()).isNull();
        assertThat(u.getPreAcceptedTermsVersion()).isNull();
    }

    @Test
    void giveUpReconcile_keepsTheFirstInstant() {
        User u = newUser();
        Instant first = Instant.parse("2026-10-20T12:00:00Z");

        assertThat(u.giveUpReconcile(first)).isTrue();
        assertThat(u.giveUpReconcile(first.plusSeconds(60))).isFalse();

        assertThat(u.getReconcileGivenUpAt()).isEqualTo(first);
    }

    @Test
    void resumeReconcile_clearsTheMark() {
        User u = newUser();
        u.giveUpReconcile(Instant.parse("2026-10-20T12:00:00Z"));

        u.resumeReconcile();

        assertThat(u.getReconcileGivenUpAt()).isNull();
    }
}
