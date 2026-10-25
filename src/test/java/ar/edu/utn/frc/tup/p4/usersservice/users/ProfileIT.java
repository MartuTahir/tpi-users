package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-36 - the route accepts person tokens in addition to MS. */
class ProfileIT extends AbstractIntegrationTest {

    @Autowired UserService users;
    @Autowired UserRepository repo;

    @Test
    void profile_does_NOT_expose_email_legajo_or_status() {
        String legajo = "L" + java.util.UUID.randomUUID().toString().substring(0, 12);
        User u = User.create("Ana", "Perez", "profile-" + java.util.UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        u.setLegajo(legajo);
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        u.mirrorGithubUsername("anaperez");
        repo.saveAndFlush(u);

        var profile = users.profile(null, u.getId(), false);

        assertThat(profile.firstNames()).isEqualTo("Ana");
        assertThat(profile.githubUsername()).isEqualTo("anaperez");
        assertThat(profile.role()).isNull();
        assertThat(profile.createdAt()).isNull();
        assertThat(profile.toString())
                .doesNotContain("profile@utn.edu.ar")
                .doesNotContain(legajo)
                .doesNotContain("ACTIVE");
    }

    @Test
    void github_contains_only_the_handle_and_never_a_URL() {
        User u = User.create("B", "Q", "gh-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        u.mirrorGithubUsername("bq");
        repo.saveAndFlush(u);
        assertThat(users.profile(null, u.getId(), false).githubUsername()).doesNotContain("http");
    }

    @Test
    void ca2_a_STUDENT_is_rejected_with_403_even_for_their_own_id() {
        User student = User.create("Student", "One", "student-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        student.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(student);

        User other = User.create("Other", "Person", "other-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        other.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(other);

        assertThatThrownBy(() -> users.profile(student.getId(), other.getId(), false))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> users.profile(student.getId(), student.getId(), false))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void ca4_an_ADMIN_can_read_any_profile() {
        User admin = User.create("Admin", "One", "admin-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.ADMIN, "v1");
        admin.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(admin);

        User target = User.create("Target", "Person", "target-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        target.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(target);

        var profile = users.profile(admin.getId(), target.getId(), false);

        assertThat(profile.firstNames()).isEqualTo("Target");
        assertThat(profile.role()).isEqualTo(Role.STUDENT);
        // Not null first: if auditing did not stamp the row, both sides would be null and still match.
        assertThat(profile.createdAt()).isNotNull()
                .isEqualTo(repo.findById(target.getId()).orElseThrow().getCreatedAt());
    }

    @Test
    void a_PROFESSOR_does_not_see_role_or_createdAt() {
        assertRoleAndCreatedAtHiddenFrom(Role.PROFESSOR);
    }

    @Test
    void a_GESTOR_does_not_see_role_or_createdAt() {
        assertRoleAndCreatedAtHiddenFrom(Role.GESTOR);
    }

    private void assertRoleAndCreatedAtHiddenFrom(Role actorRole) {
        User actor = User.create("Actor", "One", "actor-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", actorRole, "v1");
        actor.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(actor);

        User target = User.create("Target", "Person", "target-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        target.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(target);

        var profile = users.profile(actor.getId(), target.getId(), false);

        assertThat(profile.role()).isNull();
        assertThat(profile.createdAt()).isNull();
    }
}
