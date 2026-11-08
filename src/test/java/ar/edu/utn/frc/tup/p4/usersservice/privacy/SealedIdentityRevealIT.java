package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Revealing a sealed identity: scoped, confirmed, audited, and only while its term is open. */
class SealedIdentityRevealIT extends AbstractPrivacyIT {

    private String erase(User person, User admin) {
        String id = fileRequest(person, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        assertThat(call("POST", path + "/execute", admin, Map.of("confirmation", confirmation)).status())
                .isEqualTo(200);
        return id;
    }

    private Resp reveal(User caller, UUID userId, String cause, String typed) {
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", typed);
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("cause", cause);
        body.put("confirmation", confirmation);
        return call("POST", "/api/users/admin/privacy/sealed-identities/" + userId + "/reveal", caller, body);
    }

    @Test
    void an_administrator_reveals_the_identity_with_a_cause_and_leaves_a_trace() {
        Organization org = organization("reveal-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User other = person(org, Role.ADMIN);
        String email = student.getEmail();
        erase(student, admin);

        Resp revealed = reveal(admin, student.getId(), "court order 123", student.getId().toString());

        assertThat(revealed.status()).isEqualTo(200);
        assertThat(revealed.body().path("identity").path("email").asText()).isEqualTo(email);
        assertThat(revealed.body().path("retain_until").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE action = "
                + "'SEALED_IDENTITY_REVEALED' AND subject_user_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE action = "
                + "'SEALED_IDENTITY_REVEALED' AND subject_user_id = ? AND justification_id IS NOT NULL",
                Integer.class, student.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks t JOIN "
                + "privacy_admin_task_recipients r ON r.task_id = t.id WHERE t.task_type = "
                + "'SEALED_IDENTITY_REVEALED' AND t.reference_id = ? AND r.user_id = ?", Integer.class,
                student.getId().toString(), other.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_task_recipients r JOIN "
                + "privacy_admin_tasks t ON t.id = r.task_id WHERE t.task_type = 'SEALED_IDENTITY_REVEALED' "
                + "AND t.reference_id = ? AND r.user_id = ?", Integer.class, student.getId().toString(),
                admin.getId().toString())).isZero();
    }

    @Test
    void a_cause_and_the_typed_user_id_are_required() {
        Organization org = organization("reveal-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        erase(student, admin);

        assertThat(reveal(admin, student.getId(), " ", student.getId().toString()).status()).isEqualTo(400);
        Resp wrong = reveal(admin, student.getId(), "audit", "not-the-id");
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.code()).isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH");
    }

    @Test
    void another_organization_cannot_reach_a_sealed_identity() {
        Organization org = organization("reveal-c");
        Organization foreign = organization("reveal-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User stranger = person(foreign, Role.ADMIN);
        erase(student, admin);

        Resp denied = reveal(stranger, student.getId(), "curiosity", student.getId().toString());

        assertThat(denied.status()).isEqualTo(404);
        assertThat(denied.code()).isEqualTo("USERS_SEALED_IDENTITY_UNAVAILABLE");
    }

    @Test
    void the_identity_is_gone_once_its_term_ended() {
        Organization org = organization("reveal-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        erase(student, admin);
        jdbc.update("UPDATE user_identity_sealed SET retain_until = DATE_SUB(NOW(6), INTERVAL 1 DAY) "
                + "WHERE user_id = ?", student.getId().toString());

        Resp expired = reveal(admin, student.getId(), "late", student.getId().toString());

        assertThat(expired.status()).isEqualTo(404);
        assertThat(expired.code()).isEqualTo("USERS_SEALED_IDENTITY_UNAVAILABLE");
    }
}
