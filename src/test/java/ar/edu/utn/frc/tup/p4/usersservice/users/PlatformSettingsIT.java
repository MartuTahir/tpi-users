package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditEntityType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditFilter;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformSettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The git-link requirement is a persisted setting and every change to it is audited. */
class PlatformSettingsIT extends AbstractIntegrationTest {

    @Autowired PlatformSettingsService settings;
    @Autowired AuditQueryService audit;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void restoreDefault() {
        settings.changeGitLinkRequired(true);
    }

    private List<AuditEntryResponse> history() {
        return audit.search(new AuditFilter(Set.of(AuditEntityType.PLATFORM_SETTINGS), null, null, null, null),
                0, 100).items();
    }

    @Test
    void the_link_is_required_until_an_admin_says_otherwise() {
        assertThat(settings.gitLinkRequired()).isTrue();
    }

    @Test
    void a_change_is_persisted() {
        settings.changeGitLinkRequired(false);

        assertThat(settings.gitLinkRequired()).isFalse();
    }

    @Test
    void a_change_leaves_the_previous_value_in_the_audit_history() {
        int before = history().size();

        settings.changeGitLinkRequired(false);

        List<AuditEntryResponse> entries = history();
        assertThat(entries).hasSize(before + 1);
        assertThat(entries.get(0).snapshot()).containsEntry("git_link_required", true);
    }

    @Test
    void saving_the_same_value_again_is_not_a_change() {
        int before = history().size();

        settings.changeGitLinkRequired(true);

        assertThat(history()).hasSize(before);
    }

    @Test
    void the_database_refuses_a_second_row() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO platform_settings "
                + "(id, git_link_required, created_at, updated_at, lock_version) "
                + "VALUES (?, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0)", UUID.randomUUID().toString()))
                .isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("ck_platform_settings_single_row");
    }

    @Test
    void a_missing_row_reads_as_the_default_instead_of_failing() {
        jdbc.update("DELETE FROM platform_settings");
        try {
            assertThat(settings.gitLinkRequired()).isTrue();
            assertThat(settings.gitLink()).isEqualTo(new GitLinkSettingResponse(true, null, null));
        } finally {
            jdbc.update("INSERT INTO platform_settings (id, git_link_required, created_at, updated_at, lock_version) "
                    + "VALUES (?, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0)", PlatformSettings.ID.toString());
        }
    }

    @Test
    void a_change_recreates_a_missing_row_so_an_admin_can_repair_it() {
        jdbc.update("DELETE FROM platform_settings");

        GitLinkSettingResponse stored = settings.changeGitLinkRequired(false);

        assertThat(stored.gitLinkRequired()).isFalse();
        assertThat(settings.gitLink().gitLinkRequired()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM platform_settings", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT created_at IS NOT NULL FROM platform_settings", Boolean.class)).isTrue();
    }
}
