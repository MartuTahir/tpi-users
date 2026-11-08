package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyChainVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyCrypto;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RetiredLegajos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/** The erasure of users-service: A gone at once, B dissociated, C sealed, D untouched. */
class UsersLocalErasureIT extends AbstractPrivacyIT {

    @Autowired PrivacyCrypto crypto;
    @Autowired PrivacyChainVerifier verifier;
    @Autowired RetiredLegajos retired;

    private void insertPersonalRows(User person) {
        String id = person.getId().toString();
        jdbc.update("INSERT INTO user_profile_details (id, user_id, email_visible_to_course, created_at, "
                + "updated_at, lock_version) VALUES (?, ?, 0, NOW(6), NOW(6), 0)", UUID.randomUUID().toString(), id);
        jdbc.update("INSERT INTO login_history (id, user_id, logged_in_at, ip_address, created_at, updated_at, lock_version) "
                + "VALUES (?, ?, NOW(6), '127.0.0.1', NOW(6), NOW(6), 0)", UUID.randomUUID().toString(), id);
        jdbc.update("INSERT INTO notification_preferences (id, user_id, preference_key, enabled, created_at, "
                + "updated_at, lock_version) VALUES (?, ?, 'MARKETING', 0, NOW(6), NOW(6), 0)",
                UUID.randomUUID().toString(), id);
        jdbc.update("INSERT INTO user_recovery_code (id, user_id, code_hash, created_at, updated_at, "
                + "lock_version) VALUES (?, ?, 'hash', NOW(6), NOW(6), 0)", UUID.randomUUID().toString(), id);
    }

    private String erase(User person, User admin) {
        String id = fileRequest(person, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        return id;
    }

    private Resp execute(String id, User admin) {
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        return call("POST", "/api/users/admin/privacy/data-requests/" + id + "/execute", admin,
                Map.of("confirmation", confirmation));
    }

    @Test
    void category_a_is_deleted_b_is_dissociated_and_c_is_sealed() throws Exception {
        Organization org = organization("erase-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String legajo = "L" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("UPDATE users SET legajo = ? WHERE id = ?", legajo, student.getId().toString());
        insertPersonalRows(student);
        String email = student.getEmail();
        String id = erase(student, admin);

        Resp executed = execute(id, admin);

        assertThat(executed.status()).isEqualTo(200);
        assertThat(executed.body().path("status").asText()).isEqualTo("INFORMED");
        String uid = student.getId().toString();
        for (String table : List.of("user_profile_details", "notification_preferences", "user_recovery_code")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?",
                    Integer.class, uid)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE user_id = ?",
                Integer.class, uid)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE purge_after IS NOT NULL "
                + "AND deleted_at IS NULL AND user_id NOT IN (SELECT id FROM users)", Integer.class))
                .isPositive();
        Map<String, Object> row = jdbc.queryForMap("SELECT first_names, last_names, email, legajo, "
                + "password_hash, account_status, anonymized_at, deleted_at FROM users WHERE id = ?", uid);
        assertThat(row.get("first_names")).isEqualTo("Usuario");
        assertThat((String) row.get("last_names")).startsWith("anonimizado #");
        assertThat(row.get("email")).isEqualTo("erased+" + uid + "@invalid");
        assertThat(row.get("legajo")).isNull();
        assertThat((String) row.get("password_hash")).startsWith("!erased-");
        assertThat(row.get("account_status")).isEqualTo("DEACTIVATED");
        assertThat(row.get("anonymized_at")).isNotNull();
        assertThat(row.get("deleted_at")).isNotNull();
        verify(authPort).eraseEphemeralData(student.getId());

        Map<String, Object> sealed = jdbc.queryForMap("SELECT ciphertext, nonce, retain_until "
                + "FROM user_identity_sealed WHERE user_id = ?", uid);
        String identity = crypto.open((byte[]) sealed.get("ciphertext"), (byte[]) sealed.get("nonce"));
        assertThat(identity).contains(email).contains(legajo);
        assertThat(((java.time.LocalDateTime) sealed.get("retain_until"))).isAfter(java.time.LocalDateTime.now()
                .plusDays(1000));
        assertThat(retired.isRetired(org.getId(), legajo)).isTrue();
        assertThat(retired.isRetired(UUID.randomUUID(), legajo)).isFalse();
    }

    @Test
    void the_audit_copies_are_scrubbed_and_the_ledger_chain_verifies() {
        Organization org = organization("erase-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        jdbc.update("UPDATE users_audit SET email = ? WHERE id = ?", student.getEmail(), student.getId().toString());
        String id = erase(student, admin);

        execute(id, admin);

        assertThat(jdbc.queryForList("SELECT email FROM users_audit WHERE id = ?", String.class,
                student.getId().toString())).allSatisfy(email -> assertThat(email).startsWith("erased+"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger WHERE user_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);
        assertThat(verifier.verify(ChainTable.LEDGER, org.getId().toString()).intact()).isTrue();
    }

    @Test
    void the_final_notice_is_queued_with_the_real_address_before_it_is_anonymized() {
        Organization org = organization("erase-c");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = erase(student, admin);

        execute(id, admin);

        String completed = jdbc.queryForObject("SELECT payload FROM outbox_events WHERE event_type = "
                + "'EMAIL_PRIVACY_REQUEST_UPDATE' AND aggregate_id = ? AND payload LIKE '%COMPLETED%'",
                String.class, student.getId().toString());
        assertThat(completed).contains(student.getEmail());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = "
                + "'ACCOUNT_DEACTIVATED' AND aggregate_id = ?", Integer.class, student.getId().toString()))
                .isEqualTo(1);
    }

    @Test
    void an_irreversible_execution_needs_the_typed_request_number_and_an_approved_request() {
        Organization org = organization("erase-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = erase(student, admin);

        Resp wrongScope = call("POST", "/api/users/admin/privacy/data-requests/" + id + "/execute", admin,
                withConfirmation(Map.of()));

        assertThat(wrongScope.status()).isEqualTo(400);
        assertThat(wrongScope.code()).isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH");
        assertThat(execute(id, admin).status()).isEqualTo(200);
        assertThat(execute(id, admin).code()).isEqualTo("USERS_DATA_REQUEST_INVALID_STATE");
    }

    @Test
    void erasing_twice_does_not_break_what_is_already_erased() {
        Organization org = organization("erase-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = erase(student, admin);
        execute(id, admin);

        String executionId = jdbc.queryForObject("SELECT id FROM privacy_executions WHERE data_request_id = ?",
                String.class, id);

        assertThat(jdbc.queryForObject("SELECT status FROM privacy_executions WHERE id = ?", String.class,
                executionId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, student.getId().toString())).isEqualTo(1);
    }
}
