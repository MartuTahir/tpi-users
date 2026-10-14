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
                    + " OR CONCAT(first_names,' ',last_names) LIKE '%ana%' ESCAPE '!') ORDER BY created_at DESC,id DESC LIMIT 20",
            "SELECT COUNT(*) FROM whitelist_requests WHERE status='PENDING' AND created_at >= '2026-09-01'",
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
