package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyChainVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger.LedgerRehydrator;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger.LedgerReplicator;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The erasure ledger is copied to the bucket and brings back, after a restore, the people already erased. */
class LedgerRehydratorIT extends AbstractPrivacyIT {

    @Autowired LedgerReplicator replicator;
    @Autowired LedgerRehydrator rehydrator;
    @Autowired PrivacyChainVerifier verifier;
    @Autowired InMemoryPrivacyStore.Memory store;

    private void erase(User person, User admin) {
        String id = fileRequest(person, "ERASURE", "leaving").body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        String number = jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?", String.class, id);
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", number);
        assertThat(call("POST", path + "/execute", admin, Map.of("confirmation", confirmation)).status())
                .isEqualTo(200);
    }

    @Test
    void a_restored_database_erases_again_the_people_the_ledger_remembers() {
        Organization org = organization("ledger-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String originalEmail = student.getEmail();
        String uid = student.getId().toString();
        erase(student, admin);
        replicator.replicate();
        String entryId = jdbc.queryForObject("SELECT id FROM erasure_ledger WHERE user_id = ?", String.class, uid);
        String chainKey = ChainTable.LEDGER.chainKey(org.getId().toString());
        assertThat(store.list(replicator.bucket(), "ledger/" + chainKey)).hasSize(1);

        // The database goes back to a backup taken before the erasure.
        jdbc.execute((java.sql.Connection connection) -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET @privacy_chain_truncate = 1");
                statement.execute("DELETE FROM erasure_ledger WHERE id = '" + entryId + "'");
                statement.execute("SET @privacy_chain_truncate = NULL");
            }
            return null;
        });
        jdbc.update("DELETE FROM erasure_ledger_replica WHERE entry_id = ?", entryId);
        jdbc.update("UPDATE privacy_chain_heads SET last_seq = 0, last_hash = ? WHERE chain_key = ?",
                "0".repeat(64), chainKey);
        jdbc.update("DELETE FROM user_identity_sealed WHERE user_id = ?", uid);
        jdbc.update("UPDATE users SET anonymized_at = NULL, email = ?, first_names = 'Ana', "
                + "last_names = 'Perez', account_status = 'ACTIVE', deleted_at = NULL WHERE id = ?",
                originalEmail, uid);
        jdbc.update("INSERT INTO user_profile_details (id, user_id, email_visible_to_course, created_at, "
                + "updated_at, lock_version) VALUES (?, ?, 0, NOW(6), NOW(6), 0)", UUID.randomUUID().toString(), uid);

        int again = rehydrator.rehydrate();

        assertThat(again).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger WHERE id = ?", Integer.class, entryId))
                .isEqualTo(1);
        assertThat(verifier.verify(ChainTable.LEDGER, org.getId().toString()).intact()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_profile_details WHERE user_id = ?",
                Integer.class, uid)).isZero();
        assertThat(jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM users WHERE id = ?",
                Boolean.class, uid)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger WHERE user_id = ?", Integer.class,
                uid)).isEqualTo(1);
        assertThat(rehydrator.rehydrate()).isZero();
    }

    @Test
    void every_new_entry_is_replicated_once() {
        Organization org = organization("ledger-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        erase(student, admin);

        replicator.replicate();
        int second = replicator.replicate();

        assertThat(second).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger_replica r JOIN erasure_ledger l ON "
                + "l.id = r.entry_id WHERE l.user_id = ?", Integer.class, student.getId().toString())).isEqualTo(1);
    }
}
