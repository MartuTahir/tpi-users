package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V102 creates and backfills the family columns; V181 only backfills rows
 * inserted after V102, so the two versions can run in the shared stream. The
 * SQL rules must match the Java normalizer (HU #4076).
 */
class LoginHistoryFamiliesMigrationIT extends AbstractIntegrationTest {

    @Test
    void a_fresh_database_migrates_from_v1_through_latest_with_one_family_schema() {
        String schema = "login_history_fresh_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(
                new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
        admin.execute("CREATE DATABASE " + schema);
        String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + schema);

        Flyway.configure().dataSource(url, "root", MYSQL.getPassword()).load().migrate();

        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "root", MYSQL.getPassword()));
        assertThat(jdbc.queryForObject("""
                SELECT version FROM flyway_schema_history
                WHERE version IS NOT NULL ORDER BY installed_rank LIMIT 1
                """, String.class)).isEqualTo("1");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM flyway_schema_history
                WHERE version IN ('102', '181') AND success = 1
                """, Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'login_history'
                  AND column_name IN ('browser_family', 'os_family')
                """, Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'login_history'
                  AND index_name IN ('idx_login_history_user_device', 'idx_login_history_user_place')
                """, Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class)).isZero();
    }

    @Test
    void a_database_at_v180_backfills_families_on_apply_of_v181() {
        String schema = "login_history_families_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(
                new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
        admin.execute("CREATE DATABASE " + schema);
        String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + schema);
        Flyway.configure().dataSource(url, "root", MYSQL.getPassword())
                .target(MigrationVersion.fromVersion("180")).load().migrate();

        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "root", MYSQL.getPassword()));
        jdbc.execute("""
                INSERT INTO login_history (id, user_id, logged_in_at, ip_address, user_agent, country, city,
                                           created_at, updated_at)
                VALUES (UUID(), UUID(), NOW(6), '203.0.113.7',
                        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Firefox/130.0', 'AR', 'Cordoba',
                        NOW(6), NOW(6))
                """);

        Flyway.configure().dataSource(url, "root", MYSQL.getPassword())
                .target(MigrationVersion.fromVersion("181")).load().migrate();

        assertThat(jdbc.queryForObject("SELECT browser_family FROM login_history", String.class))
                .isEqualTo("Firefox");
        assertThat(jdbc.queryForObject("SELECT os_family FROM login_history", String.class))
                .isEqualTo("Windows");
    }
}
