package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuditActionTest {

    private static final Map<String, Object> LIVE = Map.of("role", "STUDENT");

    @Test
    void a_first_state_is_a_creation() {
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, null)).isEqualTo(AuditAction.CREATED);
    }

    @Test
    void setting_or_clearing_the_deletion_instant_is_a_removal_or_a_restore() {
        Map<String, Object> deleted = Map.of("deleted_at", "2026-01-01T00:00:00Z");
        Map<String, Object> restored = new HashMap<>();
        restored.put("deleted_at", null);

        // A removal that also changes the state still reads as a removal.
        assertThat(AuditAction.of(AuditEntityType.USER, deleted, List.of("account_status", "deleted_at")))
                .isEqualTo(AuditAction.REMOVED);
        assertThat(AuditAction.of(AuditEntityType.WHITELIST_ENTRY, restored, List.of("deleted_at")))
                .isEqualTo(AuditAction.RESTORED);
    }

    @Test
    void a_role_change_is_named_only_for_an_account() {
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, List.of("role", "account_status")))
                .isEqualTo(AuditAction.ROLE_CHANGED);
        assertThat(AuditAction.of(AuditEntityType.WHITELIST_ENTRY, LIVE, List.of("role")))
                .isEqualTo(AuditAction.UPDATED);
    }

    @Test
    void a_change_of_the_state_column_of_the_kind_is_a_status_change() {
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, List.of("account_status")))
                .isEqualTo(AuditAction.STATUS_CHANGED);
        assertThat(AuditAction.of(AuditEntityType.STAFF_INVITATION, LIVE, List.of("state", "revoked_at")))
                .isEqualTo(AuditAction.STATUS_CHANGED);
        assertThat(AuditAction.of(AuditEntityType.WHITELIST_REQUEST, LIVE, List.of("status")))
                .isEqualTo(AuditAction.STATUS_CHANGED);
        // `status` is the state of a request, not of an account.
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, List.of("status")))
                .isEqualTo(AuditAction.UPDATED);
    }

    @Test
    void a_write_that_changed_no_shown_column_says_so() {
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, List.of())).isEqualTo(AuditAction.UNCHANGED);
        assertThat(AuditAction.of(AuditEntityType.USER, LIVE, List.of("email"))).isEqualTo(AuditAction.UPDATED);
    }
}
