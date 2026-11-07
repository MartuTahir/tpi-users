package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrivacyAuditChainIT extends AbstractIntegrationTest {

    @Autowired PrivacyChainWriter writer;
    @Autowired PrivacyChainVerifier verifier;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    private String append(ChainTable table, String scope, String action) {
        return tx.execute(status -> writer.append(table, scope,
                Map.of("action", action, "actor_type", "PERSON", "outcome", "OK")));
    }

    @Test
    void entries_chain_and_verify_per_scope() {
        String scope = UUID.randomUUID().toString();
        append(ChainTable.AUDIT, scope, "REQUEST_CREATED");
        append(ChainTable.AUDIT, scope, "IDENTITY_VERIFIED");
        append(ChainTable.AUDIT, scope, "DECIDED");
        String other = UUID.randomUUID().toString();
        append(ChainTable.AUDIT, other, "OTHER_CHAIN");

        var result = verifier.verify(ChainTable.AUDIT, scope);

        assertThat(result.intact()).isTrue();
        assertThat(result.entries()).isEqualTo(3);
        assertThat(verifier.verify(ChainTable.AUDIT, other).entries()).isEqualTo(1);
    }

    @Test
    void update_delete_and_truncate_are_rejected() {
        String scope = UUID.randomUUID().toString();
        String id = append(ChainTable.AUDIT, scope, "X");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE privacy_audit_entries SET outcome = 'FAIL' WHERE id = ?", id))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM privacy_audit_entries WHERE id = ?", id))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE TABLE privacy_audit_entries"))
                .isInstanceOf(Exception.class);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM privacy_audit_entries WHERE id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void the_other_two_chains_are_protected_too() {
        String scope = UUID.randomUUID().toString();
        String access = append(ChainTable.ACCESS, scope, "READ");
        String log = tx.execute(status -> writer.append(ChainTable.REQUEST_LOG, scope,
                Map.of("data_request_id", UUID.randomUUID().toString(), "event", "E",
                        "actor_type", "PERSON", "actor_role", "REQUESTER")));

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE privacy_access_log SET outcome = 'X' WHERE id = ?", access))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM data_request_log WHERE id = ?", log))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE TABLE privacy_access_log"))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE TABLE data_request_log"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void an_expired_prefix_is_truncated_leaving_an_anchor_and_the_chain_still_verifies() {
        String scope = UUID.randomUUID().toString();
        append(ChainTable.AUDIT, scope, "A");
        append(ChainTable.AUDIT, scope, "B");
        append(ChainTable.AUDIT, scope, "C");

        int removed = verifier.truncatePrefix(ChainTable.AUDIT, scope, 2);

        assertThat(removed).isEqualTo(2);
        var result = verifier.verify(ChainTable.AUDIT, scope);
        assertThat(result.intact()).isTrue();
        assertThat(result.entries()).isEqualTo(1);
        // the session variable does not leak: a plain delete is rejected again
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM privacy_audit_entries WHERE chain_key = ?",
                ChainTable.AUDIT.chainKey(scope))).hasMessageContaining("append-only");
        // and appending keeps working after the truncation
        append(ChainTable.AUDIT, scope, "D");
        assertThat(verifier.verify(ChainTable.AUDIT, scope).intact()).isTrue();
    }
}
