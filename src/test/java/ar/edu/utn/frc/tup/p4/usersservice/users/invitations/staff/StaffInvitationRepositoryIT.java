package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StaffInvitationRepositoryIT extends AbstractIntegrationTest {
    @Autowired StaffInvitationRepository repository;
    @Autowired JdbcTemplate jdbc;

    @Test
    void entityAndAuditSchemaFollowTheAuditedTableConvention() {
        assertThat(StaffInvitation.class.getSuperclass()).isEqualTo(BaseAuditableEntity.class);
        assertThat(StaffInvitation.class.isAnnotationPresent(AuditedTable.class)).isTrue();
        assertColumns("staff_invitations", "id", "lock_version", "created_user", "created_service",
                "created_trace_id", "last_updated_user", "last_updated_service", "last_updated_trace_id");
        assertColumns("staff_invitations_audit", "id", "lock_version", "created_user", "created_service",
                "created_trace_id", "last_updated_user", "last_updated_service", "last_updated_trace_id");
        assertThat(columns("staff_invitations_audit")).doesNotContain("token_hash");
    }

    @Test
    void activeWhitelistEntryHasOneLiveInvitationAndRowCanBeLocked() {
        UUID whitelistId = UUID.randomUUID();
        StaffInvitation invitation = repository.saveAndFlush(create(whitelistId, UUID.randomUUID()));
        assertThatThrownBy(() -> repository.saveAndFlush(create(whitelistId, UUID.randomUUID())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Transactional
    void terminalInvitationAllowsReplacementAndRowCanBeLocked() {
        UUID whitelistId = UUID.randomUUID();
        StaffInvitation invitation = repository.saveAndFlush(create(whitelistId, UUID.randomUUID()));
        invitation.markRevoked(Instant.now());
        repository.saveAndFlush(invitation);
        StaffInvitation replacement = repository.saveAndFlush(create(whitelistId, UUID.randomUUID()));
        assertThat(replacement.getId()).isNotEqualTo(invitation.getId());
        assertThat(repository.findByIdForUpdate(replacement.getId())).contains(replacement);
    }

    @Test
    void storesOnlyFortyThreeCharacterTokenHashWithUniqueConstraint() {
        UUID whitelistId = UUID.randomUUID();
        String hash = "A".repeat(43);
        StaffInvitation saved = repository.saveAndFlush(StaffInvitation.create(whitelistId,
                "person@example.edu", Role.PROFESSOR, UUID.randomUUID(), null, null,
                hash, 1, Instant.now().plusSeconds(604800)));
        assertThat(saved.getTokenHash()).hasSize(43).isEqualTo(hash);
        assertThatThrownBy(() -> repository.saveAndFlush(StaffInvitation.create(UUID.randomUUID(),
                "other@example.edu", Role.GESTOR, UUID.randomUUID(), null, null,
                hash, 1, Instant.now().plusSeconds(604800))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static StaffInvitation create(UUID whitelistId, UUID inviter) {
        return StaffInvitation.create(whitelistId, "person@example.edu", Role.PROFESSOR,
                inviter, null, null, UUID.randomUUID() + "1234567",
                1, Instant.now().plusSeconds(604800));
    }

    private void assertColumns(String table, String... expected) {
        assertThat(columns(table)).contains(expected);
    }

    private java.util.List<String> columns(String table) {
        return jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = ?", String.class, table);
    }
}
