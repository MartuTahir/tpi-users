package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A database that already ran develop up to the unique legajo (V88) must upgrade by applying only the login
 * history migration (V89), with every earlier migration left exactly as it was.
 */
class LoginHistoryMigrationIT extends AbstractIntegrationTest {

    @Test
    void a_database_at_v88_gets_login_history_as_v89_and_keeps_what_it_had() {
        String schema = "login_history_migration_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
        admin.execute("CREATE DATABASE " + schema);
        String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + schema);
        Flyway.configure().dataSource(url, "root", MYSQL.getPassword())
                .target(MigrationVersion.fromVersion("88")).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "root", MYSQL.getPassword()));
        assertThat(tableCount(jdbc, "login_history")).as("login_history before the upgrade").isZero();
        List<String> before = appliedVersions(jdbc);

        // Up to V89 only: a later migration must not make this test fail for an unrelated change.
        Flyway.configure().dataSource(url, "root", MYSQL.getPassword())
                .target(MigrationVersion.fromVersion("89")).load().migrate();

        assertThat(tableCount(jdbc, "login_history")).as("login_history after the upgrade").isOne();
        List<String> after = appliedVersions(jdbc);
        assertThat(after).startsWith(before.toArray(new String[0]));
        assertThat(after.subList(before.size(), after.size())).containsExactly("89:login history");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'user_git_provider_links' AND column_name = 'author_email'
                """, Integer.class)).as("the Bitbucket column from V87 is still there").isOne();
    }

    private static Integer tableCount(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
                Integer.class, table);
    }

    private static List<String> appliedVersions(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "SELECT CONCAT(version, ':', description) FROM flyway_schema_history "
                        + "WHERE version IS NOT NULL ORDER BY installed_rank",
                String.class);
    }
}
