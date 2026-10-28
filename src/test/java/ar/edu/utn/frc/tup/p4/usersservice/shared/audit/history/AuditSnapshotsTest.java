package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An entry of the audit log reads the same whether it came from a history table
 * or from the current row, so both must show the same columns in the same order.
 */
class AuditSnapshotsTest {

    @Test
    void every_kind_of_entity_shows_the_same_columns_in_its_history_and_in_its_current_row() {
        assertThat(AuditSnapshots.USER_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.USER_HISTORY.names());
        assertThat(AuditSnapshots.WHITELIST_ENTRY_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.WHITELIST_ENTRY_HISTORY.names());
        assertThat(AuditSnapshots.WHITELIST_REQUEST_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.WHITELIST_REQUEST_HISTORY.names());
        assertThat(AuditSnapshots.SERVICE_CLIENT_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.SERVICE_CLIENT_HISTORY.names());
        assertThat(AuditSnapshots.GIT_PROVIDER_LINK_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.GIT_PROVIDER_LINK_HISTORY.names());
        assertThat(AuditSnapshots.PLATFORM_SETTINGS_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.PLATFORM_SETTINGS_HISTORY.names());
        assertThat(AuditSnapshots.LEGAL_SETTINGS_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.LEGAL_SETTINGS_HISTORY.names());
        assertThat(AuditSnapshots.STAFF_INVITATION_CURRENT.names())
                .containsExactlyElementsOf(AuditSnapshots.STAFF_INVITATION_HISTORY.names());
    }

    @Test
    void no_kind_of_entity_shows_a_credential() {
        assertThat(AuditSnapshots.USER_CURRENT.names())
                .noneMatch(name -> name.contains("password_hash") || name.contains("secret")
                        || name.contains("token"));
        assertThat(AuditSnapshots.SERVICE_CLIENT_CURRENT.names()).doesNotContain("secret_hash");
        assertThat(AuditSnapshots.STAFF_INVITATION_CURRENT.names()).doesNotContain("token_hash");
    }

    @Test
    void organization_scoped_kinds_show_their_organization_and_platform_only_kinds_do_not() {
        assertThat(AuditSnapshots.USER_HISTORY.names()).contains("organization_id");
        assertThat(AuditSnapshots.USER_CURRENT.names()).contains("organization_id");
        assertThat(AuditSnapshots.WHITELIST_ENTRY_CURRENT.names()).contains("organization_id");
        assertThat(AuditSnapshots.WHITELIST_REQUEST_CURRENT.names()).contains("organization_id");
        assertThat(AuditSnapshots.GIT_PROVIDER_LINK_CURRENT.names()).contains("organization_id");
        assertThat(AuditSnapshots.STAFF_INVITATION_HISTORY.names()).contains("organization_id");
        assertThat(AuditSnapshots.STAFF_INVITATION_CURRENT.names()).contains("organization_id");
        assertThat(AuditSnapshots.SERVICE_CLIENT_CURRENT.names()).doesNotContain("organization_id");
        assertThat(AuditSnapshots.PLATFORM_SETTINGS_CURRENT.names()).doesNotContain("organization_id");
        assertThat(AuditSnapshots.LEGAL_SETTINGS_CURRENT.names()).doesNotContain("organization_id");
    }
}
