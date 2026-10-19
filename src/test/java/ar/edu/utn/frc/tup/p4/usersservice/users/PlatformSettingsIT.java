package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditEntityType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditFilter;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.AuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformSettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The git-link requirement is a persisted setting and every change to it is audited. */
class PlatformSettingsIT extends AbstractIntegrationTest {

    @Autowired PlatformSettingsService settings;
    @Autowired AuditQueryService audit;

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
}
