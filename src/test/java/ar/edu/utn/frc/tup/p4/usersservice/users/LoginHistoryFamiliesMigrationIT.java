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
 * V181 backfills {@code browser_family}/{@code os_family} on rows written before
 * it, so the new-device EXISTS queries never see NULL families after deploy
 * (HU #4076). A legacy row inserted at V180 with a known user agent must resolve
 * to the same families the Java normalizer derives at runtime.
 */
class LoginHistoryFamiliesMigrationIT extends AbstractIntegrationTest {

    @Test
    void a_database_at_v180_backfills_families_on_apply_of_v181() {
        String schema = "login_history_families_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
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
