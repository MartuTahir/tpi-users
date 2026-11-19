package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Upgrade legacy rows from V85 on an isolated schema in the existing test MySQL. */
class WhitelistRequestExpirationMigrationIT extends AbstractIntegrationTest {

    @Test
    void migrationBackfillsBothTablesAndPreservesPendingUniqueness() {
        String schema = "whitelist_migration_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
        admin.execute("CREATE DATABASE " + schema);
        String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + schema);
        Flyway.configure().dataSource(url, "root", MYSQL.getPassword())
                .target(MigrationVersion.fromVersion("85")).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "root", MYSQL.getPassword()));
        String id = UUID.randomUUID().toString();
        insertLegacy(jdbc, id);
        jdbc.update("""
                INSERT INTO whitelist_requests_audit
                  (id, requested_email, requested_by, reason, status, created_at, updated_at, lock_version)
                SELECT id, requested_email, requested_by, reason, status, created_at, updated_at, lock_version
                FROM whitelist_requests WHERE id = ?
                """, id);

        Flyway.configure().dataSource(url, "root", MYSQL.getPassword()).load().migrate();

        for (String table : new String[]{"whitelist_requests", "whitelist_requests_audit"}) {
            assertThat(jdbc.queryForObject("SELECT expires_at = DATE_ADD(created_at, INTERVAL 7 DAY) FROM "
                    + table + " WHERE id = ?", Boolean.class, id)).isTrue();
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT(data_type, ':', datetime_precision, ':', is_nullable)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE() AND table_name = ? AND column_name = 'expires_at'
                    """, String.class, table)).isEqualTo("datetime:6:NO");
        }
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'whitelist_requests'
                  AND index_name = 'idx_whitelist_requests_due' ORDER BY seq_in_index
                """, String.class)).containsExactly("status", "expires_at");
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'whitelist_requests'
                  AND index_name = 'uq_whitelist_requests_organization_pending' ORDER BY seq_in_index
                """, String.class)).containsExactly("organization_id", "pending_email");
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'whitelist_requests'
                  AND index_name = 'uq_whitelist_requests_platform_pending' ORDER BY seq_in_index
                """, String.class)).containsExactly("platform_pending_email");
        assertThat(jdbc.queryForObject("""
                SELECT extra FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'whitelist_requests' AND column_name = 'pending_email'
                """, String.class)).contains("STORED GENERATED");
        assertThat(jdbc.queryForObject("""
                SELECT column_type FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'whitelist_requests' AND column_name = 'status'
                """, String.class)).isEqualTo("varchar(20)");
        assertThatThrownBy(() -> insertNew(jdbc)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE whitelist_requests SET status = 'EXPIRED' WHERE id = ?", id);
        insertNew(jdbc);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM whitelist_requests WHERE status = 'PENDING'", Integer.class))
                .isEqualTo(1);
    }

    private void insertLegacy(JdbcTemplate jdbc, String id) {
        jdbc.update("""
                INSERT INTO whitelist_requests
                  (id, requested_email, requested_by, reason, status, created_at, updated_at)
                VALUES (?, 'legacy@utn.edu.ar', ?, 'Reason', 'PENDING', '2020-01-01', '2020-01-01')
                """, id, UUID.randomUUID().toString());
    }

    private void insertNew(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO whitelist_requests
                  (id, requested_email, requested_by, reason, status, created_at, updated_at, expires_at)
                VALUES (?, 'legacy@utn.edu.ar', ?, 'Reason', 'PENDING', '2030-01-01', '2030-01-01', '2030-01-08')
                """, UUID.randomUUID().toString(), UUID.randomUUID().toString());
    }
}
