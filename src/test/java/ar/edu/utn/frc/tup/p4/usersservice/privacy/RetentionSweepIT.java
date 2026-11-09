package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The platform automations: sweep (dry run first), restore and chain truncation. */
class RetentionSweepIT extends AbstractPrivacyIT {

    private static final String PLATFORM = "/api/users/platform/privacy";

    private Resp platform(String path, User caller, Map<String, Object> body) {
        return call("POST", PLATFORM + path, caller, (UUID) null, body);
    }

    private Map<String, Object> typed(String word) {
        Map<String, Object> confirmation = confirmation();
        if (word != null) {
            confirmation.put("typed_scope", word);
        }
        return confirmation;
    }

    private String dissociatedLogin(boolean due) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO login_history (id, user_id, logged_in_at, ip_address, created_at, updated_at, "
                + "lock_version, purge_after) VALUES (?, ?, NOW(6), '127.0.0.1', NOW(6), NOW(6), 0, "
                + (due ? "DATE_SUB(NOW(6), INTERVAL 1 DAY)" : "DATE_ADD(NOW(6), INTERVAL 30 DAY)") + ")", id,
                UUID.randomUUID().toString());
        return id;
    }

    @Test
    void a_dry_run_counts_and_touches_nothing_and_the_real_run_needs_the_typed_word() {
        User superAdmin = superAdmin();
        String due = dissociatedLogin(true);
        String later = dissociatedLogin(false);

        Resp dry = platform("/retention-sweeps", superAdmin, Map.of("confirmation", typed(null)));

        assertThat(dry.status()).isEqualTo(200);
        assertThat(dry.body().path("dry_run").asBoolean()).isTrue();
        assertThat(dry.body().path("counts").path("login_history").asInt()).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE id = ?", Integer.class, due))
                .isEqualTo(1);
        assertThat(platform("/retention-sweeps", superAdmin,
                Map.of("dry_run", false, "confirmation", typed(null))).code())
                .isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH");

        Resp real = platform("/retention-sweeps", superAdmin,
                Map.of("dry_run", false, "confirmation", typed("SWEEP")));

        assertThat(real.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE id = ?", Integer.class, due))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE id = ?", Integer.class, later))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE event_type = "
                + "'RETENTION_SWEEP_COMPLETED'", Integer.class)).isPositive();
    }

    @Test
    void a_sealed_identity_past_its_term_goes_unless_the_person_is_under_a_hold() {
        User superAdmin = superAdmin();
        String free = UUID.randomUUID().toString();
        String held = UUID.randomUUID().toString();
        for (String user : new String[] {free, held}) {
            jdbc.update("INSERT INTO user_identity_sealed (user_id, scope_key, ciphertext, nonce, key_version, "
                    + "retain_until, sealed_at) VALUES (?, 'PLATFORM', ?, ?, 1, DATE_SUB(NOW(6), INTERVAL 1 DAY), "
                    + "NOW(6))", user, new byte[] {1, 2, 3}, new byte[12]);
        }
        jdbc.update("INSERT INTO retention_holds (id, user_id, scope_key, reason_code, status, "
                + "expected_services, placed_by, placed_at) VALUES (?, ?, 'PLATFORM', 'AUDIT', 'ACTIVE', 'users', "
                + "?, NOW(6))", UUID.randomUUID().toString(), held, superAdmin.getId().toString());

        platform("/retention-sweeps", superAdmin, Map.of("dry_run", false, "confirmation", typed("SWEEP")));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, free)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_identity_sealed WHERE user_id = ?",
                Integer.class, held)).isEqualTo(1);
    }

    @Test
    void a_restore_is_recorded_and_needs_the_typed_word() {
        User superAdmin = superAdmin();

        assertThat(platform("/restores", superAdmin, Map.of("confirmation", typed(null))).code())
                .isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH");
        Resp restored = platform("/restores", superAdmin, Map.of("confirmation", typed("RESTORE")));

        assertThat(restored.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_restores WHERE started_by = ? AND "
                + "status = 'COMPLETED'", Integer.class, superAdmin.getId().toString())).isEqualTo(1);
    }

    @Test
    void recent_chain_entries_cannot_be_truncated() {
        User superAdmin = superAdmin();
        Organization org = organization("trunc-a");
        person(org, Role.ADMIN);
        String chain = "AUDIT";
        Map<String, Object> body = Map.of("table", chain, "scope_key", PrivacyScope.PLATFORM, "up_to_seq", 1,
                "confirmation", typed("audit:PLATFORM"));

        Resp refused = platform("/chains/truncate", superAdmin, body);

        assertThat(refused.status()).isIn(422, 400);
    }
}
