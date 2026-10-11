package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationPreferenceRepositoryIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void schemaAndEntityFollowAuditedPreferenceContract() {
        assertThat(BaseAuditableEntity.class.isAssignableFrom(NotificationPreference.class)).isTrue();
        assertThat(NotificationPreference.class.getAnnotation(AuditedTable.class)).isNotNull();

        Set<String> columns = jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = database() and table_name = 'notification_preferences'
                """, String.class).stream().collect(Collectors.toSet());
        assertThat(columns).contains("id", "user_id", "preference_key", "enabled", "lock_version",
                "created_service", "created_user", "created_trace_id", "last_updated_service",
                "last_updated_user", "last_updated_trace_id");

        Set<String> auditColumns = jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = database() and table_name = 'notification_preferences_audit'
                """, String.class).stream().collect(Collectors.toSet());
        assertThat(auditColumns).contains("id", "user_id", "preference_key", "enabled",
                "lock_version", "created_service", "created_user", "created_trace_id",
                "last_updated_service", "last_updated_user", "last_updated_trace_id");

        String uniquePair = jdbc.queryForObject("""
                select group_concat(column_name order by seq_in_index)
                from information_schema.statistics
                where table_schema = database() and table_name = 'notification_preferences'
                  and index_name = 'uq_notification_preferences_user_key'
                  and non_unique = 0
                """, String.class);
        assertThat(uniquePair).isEqualTo("user_id,preference_key");
    }
}
