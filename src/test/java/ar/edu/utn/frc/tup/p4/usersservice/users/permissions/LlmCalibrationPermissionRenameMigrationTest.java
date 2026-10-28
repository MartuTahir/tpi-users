package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class LlmCalibrationPermissionRenameMigrationTest {

    @Test
    void migrationMovesPackItemsAndDirectGrantsIdempotently() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains(
                "DROP TEMPORARY TABLE IF EXISTS users_llm_calibration_permission_users",
                "INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)",
                "SELECT pack_id, 'llm.calibrations.read'",
                "DELETE FROM permission_pack_items",
                "INSERT INTO user_permission_grants (user_id, permission_code, effect, created_by_user_id, created_at)",
                "SELECT source_grant.user_id, 'llm.calibrations.read', source_grant.effect",
                "DELETE FROM user_permission_grants");
        assertThat(migration.indexOf("INSERT IGNORE INTO permission_pack_items"))
                .isLessThan(migration.indexOf("DELETE FROM permission_pack_items"));
        assertThat(migration.indexOf("INSERT INTO user_permission_grants"))
                .isLessThan(migration.indexOf("DELETE FROM user_permission_grants"));
    }

    @Test
    void migrationAdvancesEachAffectedAccountOnceBeforeChangingItsAssignments() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains(
                "CREATE TEMPORARY TABLE users_llm_calibration_permission_users",
                "INSERT IGNORE INTO users_llm_calibration_permission_users (user_id)",
                "FROM user_pack_assignments AS assignment",
                "FROM user_permission_grants",
                "INSERT INTO account_access_versions (user_id, version, updated_at)",
                "version = account_access_versions.version + 1");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    @Test
    void migrationPreservesDenyWhenBothGrantCodesExist() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains(
                "WHEN user_permission_grants.effect = 'DENY' THEN user_permission_grants.created_by_user_id",
                "WHEN VALUES(effect) = 'DENY' OR VALUES(created_at) > user_permission_grants.created_at",
                "WHEN user_permission_grants.effect = 'DENY' OR VALUES(effect) = 'DENY' THEN 'DENY'");
        assertThat(migration).contains("llm.calibration.read service scope is not changed");
    }

    private static String readMigration() throws IOException {
        try (InputStream migration = LlmCalibrationPermissionRenameMigrationTest.class.getResourceAsStream(
                "/db/migration/V180__rename_llm_calibration_read_permission.sql")) {
            return new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
