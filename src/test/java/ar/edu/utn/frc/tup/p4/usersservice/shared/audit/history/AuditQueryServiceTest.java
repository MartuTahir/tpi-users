package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** The log refuses to start with a kind of entity it cannot read. */
class AuditQueryServiceTest {

    private static AuditSource<UserAudit, User> userSource() {
        return new AuditSource<>(AuditEntityType.USER, mock(UserAuditRepository.class), User.class,
                mock(CurrentStateReader.class), AuditSnapshots.USER_HISTORY, AuditSnapshots.USER_CURRENT, true);
    }

    @Test
    void a_kind_of_entity_without_a_source_fails_at_startup_instead_of_returning_nothing() {
        assertThatThrownBy(() -> new AuditQueryService(List.of(userSource()), mock(AuditSortedReader.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("No audit source for " + AuditEntityType.WHITELIST_ENTRY);
        assertThatThrownBy(() -> new AuditQueryService(List.of(), mock(AuditSortedReader.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("No audit source for " + AuditEntityType.USER);
    }

    @Test
    void two_sources_for_one_kind_fail_at_startup_instead_of_one_replacing_the_other() {
        assertThatThrownBy(() -> new AuditQueryService(List.<AuditSource<?, ?>>of(userSource(), userSource()),
                mock(AuditSortedReader.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("More than one audit source for " + AuditEntityType.USER);
    }
}
