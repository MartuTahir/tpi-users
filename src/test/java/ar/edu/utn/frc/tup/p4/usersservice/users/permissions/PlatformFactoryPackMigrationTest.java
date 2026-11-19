package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class PlatformFactoryPackMigrationTest {

    private static final Set<String> ADDED_PERMISSIONS = Set.of(
            "notifications.categories.write", "notifications.templates.write", "notifications.triggers.write",
            "sandbox.grading-profile.write");

    @Test
    void migrationAddsOnlyThePlatformPackPermissionsDefinedByTheCatalogue() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "pack.pack_key = 'PLATFORM_SUPER_ADMIN'",
                "pack.organization_id IS NULL",
                "pack.kind = 'SYSTEM'",
                "pack.holder_kind = 'PLATFORM'",
                "pack.deleted_at IS NULL");
        for (String permission : ADDED_PERMISSIONS) {
            assertThat(migration.split(Pattern.quote("'" + permission + "'"), -1))
                    .as("permission appears in the version check and insert: %s", permission)
                    .hasSize(3);
        }
    }

    @Test
    void migrationAdvancesAssignedAccountsOnceWhenAnyPermissionIsMissing() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains(
                "INSERT INTO account_access_versions (user_id, version, updated_at)",
                "SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)",
                "JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id",
                "ON DUPLICATE KEY UPDATE",
                "version = account_access_versions.version + 1",
                "NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static String readMigration() throws IOException {
        try (InputStream migration = PlatformFactoryPackMigrationTest.class.getResourceAsStream(
                "/db/migration/V177__platform_notifications_pack_permissions.sql")) {
            return new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
