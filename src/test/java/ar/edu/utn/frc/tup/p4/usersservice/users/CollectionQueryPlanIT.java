package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** Reproducible MySQL query-plan diagnostics; no timing or optimizer-specific assertions. */
@Transactional
class CollectionQueryPlanIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate jdbc;

    @Test
    void actual_database_and_searched_columns_use_mysql_84_case_and_accent_insensitive_collation() {
        assertThat(jdbc.queryForObject("SELECT VERSION()", String.class)).startsWith("8.4.");
        assertThat(jdbc.queryForObject("SELECT @@collation_server", String.class)).isEqualTo("utf8mb4_0900_ai_ci");
        assertThat(jdbc.queryForObject("SELECT @@collation_database", String.class)).isEqualTo("utf8mb4_0900_ai_ci");
        var tables = jdbc.queryForList("""
                SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users','email_whitelist','whitelist_requests','login_history')
                """);
        assertThat(tables).hasSize(4);
        assertThat(tables).allSatisfy(table -> assertThat(table.get("TABLE_COLLATION")).isEqualTo("utf8mb4_0900_ai_ci"));
        var columns = jdbc.queryForList("""
                SELECT CONCAT(TABLE_NAME, '.', COLUMN_NAME) AS searched_column, COLLATION_NAME AS collation_name
                FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND
                ((TABLE_NAME = 'users' AND COLUMN_NAME IN ('email', 'first_names', 'last_names'))
                OR (TABLE_NAME = 'email_whitelist' AND COLUMN_NAME = 'email')
                OR (TABLE_NAME = 'whitelist_requests' AND COLUMN_NAME = 'requested_email')
                OR (TABLE_NAME = 'login_history' AND COLUMN_NAME IN ('country', 'city')))
                """);
        assertThat(columns).hasSize(7);
        assertThat(columns).allSatisfy(column -> assertThat(column.get("collation_name")).isEqualTo("utf8mb4_0900_ai_ci"));
        System.out.println("COLLECTION_COLLATIONS " + columns);
        assertThat(jdbc.queryForList("SHOW INDEX FROM login_history")).anySatisfy(index ->
                assertThat(index.get("Key_name")).isEqualTo("idx_login_history_user_time"));
    }

    @Test
    void explain_representative_filtered_content_and_count_queries() {
        for (int index = 0; index < 1000; index++) {
            jdbc.update("""
                    INSERT INTO email_whitelist (id, email, added_by, role, created_at, updated_at)
                    VALUES (UUID(), ?, UUID(), 'PROFESSOR', '2026-09-01 00:00:00', '2026-09-01 00:00:00')
                    """, "plan-" + index + "@example.com");
        }
        String[] queries = {
            "SELECT id FROM email_whitelist WHERE deleted_at IS NULL AND email LIKE '%plan-99%' ESCAPE '!'"
                    + " AND role IN ('GESTOR','PROFESSOR') ORDER BY created_at DESC,id DESC LIMIT 8",
            "SELECT COUNT(*) FROM email_whitelist WHERE deleted_at IS NULL AND email LIKE '%plan-99%' ESCAPE '!'"
                    + " AND role IN ('GESTOR','PROFESSOR')",
            "SELECT id FROM users WHERE deleted_at IS NULL AND (email LIKE '%ana%' ESCAPE '!'"
                    + " OR CONCAT(CONCAT(COALESCE(first_names,''),' '),COALESCE(last_names,'')) LIKE '%ana%' ESCAPE '!')"
                    + " ORDER BY created_at DESC,id DESC LIMIT 20",
            "SELECT COUNT(*) FROM whitelist_requests WHERE status='PENDING' AND created_at >= '2026-09-01'",
            "SELECT status,COUNT(*) FROM whitelist_requests WHERE status IN ('PENDING','APPROVED')"
                    + " AND requested_email LIKE '%plan%' ESCAPE '!' GROUP BY status",
            "SELECT id FROM login_history WHERE user_id='00000000-0000-0000-0000-000000000000'"
                    + " AND deleted_at IS NULL AND country='AR' AND logged_in_at >= '2026-09-01'"
                    + " ORDER BY logged_in_at DESC,id DESC LIMIT 10"
        };
        for (String query : queries) {
            var plan = jdbc.queryForList("EXPLAIN " + query);
            assertThat(plan).isNotEmpty();
            System.out.println("COLLECTION_EXPLAIN " + query + " -> " + plan);
        }
        assertThat(jdbc.queryForObject(queries[1], Long.class)).isEqualTo(11);
    }
}
