package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Matrix of the shared contract's classification table (contract v2, E2):
 * no account, STUDENT ACTIVE, STUDENT PENDING_EMAIL, STUDENT PENDING_COURSE,
 * other roles, DEACTIVATED, and the newest-row rule.
 */
class InvitationClassifierTest {

    private final InvitationClassifier classifier = new InvitationClassifier();

    private User user(String email, Role role, AccountStatus status) {
        User u = User.create("Ana", "Perez", email, "$2a$12$h", role, "v1");
        u.forceStatusForTest(status);
        return u;
    }

    @Test
    void no_account_is_NEW() {
        assertThat(classifier.classify(null))
                .isEqualTo(InvitationClassification.of(InvitationKind.NEW));
    }

    @Test
    void active_student_is_EXISTING() {
        User u = user("active@utn.edu.ar", Role.STUDENT, AccountStatus.ACTIVE);

        assertThat(classifier.classify(u)).isEqualTo(InvitationClassification.of(InvitationKind.EXISTING));
    }

    @Test
    void pending_email_student_is_RESUME() {
        User u = user("pending-email@utn.edu.ar", Role.STUDENT, AccountStatus.PENDING_EMAIL);

        assertThat(classifier.classify(u)).isEqualTo(InvitationClassification.of(InvitationKind.RESUME));
    }

    @Test
    void pending_course_student_is_RESUME() {
        User u = user("pending-course@utn.edu.ar", Role.STUDENT, AccountStatus.PENDING_COURSE);

        assertThat(classifier.classify(u)).isEqualTo(InvitationClassification.of(InvitationKind.RESUME));
    }

    @Test
    void deactivated_student_is_SKIPPED_DEACTIVATED() {
        User u = user("deactivated@utn.edu.ar", Role.STUDENT, AccountStatus.PENDING_COURSE);
        u.deactivate();

        assertThat(classifier.classify(u))
                .isEqualTo(InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED));
    }

    @Test
    void deactivated_professor_is_SKIPPED_DEACTIVATED_not_NOT_A_STUDENT() {
        // The deleted row beats the role rule: a closed account is closed.
        User u = user("prof-deactivated@utn.edu.ar", Role.PROFESSOR, AccountStatus.ACTIVE);
        u.deactivate();

        assertThat(classifier.classify(u))
                .isEqualTo(InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED));
    }

    @Test
    void other_roles_are_SKIPPED_NOT_A_STUDENT() {
        for (Role role : List.of(Role.PROFESSOR, Role.GESTOR, Role.ADMIN)) {
            User u = user(role.name().toLowerCase() + "@utn.edu.ar", role, AccountStatus.ACTIVE);

            assertThat(classifier.classify(u))
                    .as("role %s", role)
                    .isEqualTo(InvitationClassification.skipped(InvitationSkipReason.NOT_A_STUDENT));
        }
    }

    @Test
    void a_deleted_row_without_the_status_is_still_DEACTIVATED() {
        // deactivate() sets both, but a row soft-deleted by another path must
        // not slip through as live.
        User u = user("deleted-row@utn.edu.ar", Role.STUDENT, AccountStatus.ACTIVE);
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.deactivate();

        assertThat(classifier.classify(u))
                .isEqualTo(InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED));
    }

    @Test
    void latestByEmail_keeps_the_newest_row_per_normalized_email() throws Exception {
        String nowOld = "Old@UTN.edu.ar";
        User old = user(nowOld, Role.STUDENT, AccountStatus.ACTIVE);
        old.deactivate();
        Thread.sleep(3);
        User fresh = user(nowOld, Role.STUDENT, AccountStatus.ACTIVE);
        User other = user("other@utn.edu.ar", Role.STUDENT, AccountStatus.ACTIVE);

        Map<String, User> latest = classifier.latestByEmail(List.of(old, fresh, other));

        assertThat(latest).containsOnlyKeys("old@utn.edu.ar", "other@utn.edu.ar");
        assertThat(latest.get("old@utn.edu.ar")).isSameAs(fresh);
    }

    @Test
    void latestByEmail_ties_break_by_id_deterministically() {
        User a = user("tie@utn.edu.ar", Role.STUDENT, AccountStatus.ACTIVE);
        User b = user("tie@utn.edu.ar", Role.STUDENT, AccountStatus.ACTIVE);
        // Same factory timestamp is possible on a coarse clock: force it.
        setCreatedAt(b, a.getCreatedAt());

        User expected = a.getId().compareTo(b.getId()) >= 0 ? a : b;
        Map<String, User> latest = classifier.latestByEmail(List.of(a, b));

        assertThat(latest.get("tie@utn.edu.ar")).isSameAs(expected);
    }

    private static void setCreatedAt(User user, java.time.Instant instant) {
        try {
            var field = ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity.class
                    .getDeclaredField("createdAt");
            field.setAccessible(true);
            field.set(user, instant);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
