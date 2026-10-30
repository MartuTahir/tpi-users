package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationGitPermissionsMigrationTest {

    private static final String CODE = "backoffice.git.write";
    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationMovesExactlyTheGitWritePairBetweenTheAdminAndPlatformPacks() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v209.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix.json");
        Set<String> expectedAdded = new HashSet<>();
        Set<String> expectedRemoved = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            boolean before = holds(previous.path("packs").path(pack.getKey()));
            boolean after = holds(pack.getValue());
            String holder = "|" + FactoryPack.valueOf(pack.getKey()).kind().name() + "|";
            if (after && !before) {
                expectedAdded.add(pack.getKey() + holder + CODE);
            }
            if (before && !after) {
                expectedRemoved.add(pack.getKey() + holder + CODE);
            }
        });

        String migration = readMigration();
        int removeStart = migration.indexOf("INSERT INTO users_organization_git_pack_permissions_to_remove");
        assertThat(removeStart).isPositive();
        assertThat(pairs(migration.substring(0, removeStart))).containsExactlyInAnyOrderElementsOf(expectedAdded);
        assertThat(pairs(migration.substring(removeStart, migration.indexOf("DROP TEMPORARY TABLE IF EXISTS "
                + "users_organization_git_affected_users"))))
                .containsExactlyInAnyOrderElementsOf(expectedRemoved);
        assertThat(expectedAdded).containsExactlyInAnyOrder("ADMIN|ORGANIZATION|" + CODE,
                "ORG_ADMIN|ORGANIZATION|" + CODE);
        assertThat(expectedRemoved).containsExactly("PLATFORM_SUPER_ADMIN|PLATFORM|" + CODE);
    }

    @Test
    void migrationUsesTheRealColumnTypesAndOnlyTouchesSystemPacks() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains("pack_key VARCHAR(60)", "holder_kind VARCHAR(12)",
                "permission_code VARCHAR(120)", "user_id CHAR(36)",
                "COLLATE=utf8mb4_0900_ai_ci", "pack.kind = 'SYSTEM'", "pack.organization_id IS NULL",
                "ON DUPLICATE KEY UPDATE", "INSERT IGNORE INTO permission_pack_items");
    }

    @Test
    void migrationRunsEveryRealTableChangeInOneTransaction() throws IOException {
        String migration = readMigration();

        int transactionStart = migration.indexOf("START TRANSACTION;");
        int transactionEnd = migration.indexOf("COMMIT;");
        int versionInsert = migration.indexOf("INSERT INTO account_access_versions");
        int itemInsert = migration.indexOf("INSERT IGNORE INTO permission_pack_items");
        int itemDelete = migration.indexOf("DELETE item");
        int seenInsert = migration.indexOf("INSERT IGNORE INTO permission_catalog_seen_codes");
        int scopeInsert = migration.indexOf("INSERT IGNORE INTO service_client_scopes");
        int scopeDelete = migration.indexOf("DELETE FROM service_client_scopes");

        assertThat(transactionStart).isPositive();
        assertThat(transactionEnd).isGreaterThan(transactionStart);
        assertThat(versionInsert).isGreaterThan(transactionStart);
        assertThat(itemInsert).isGreaterThan(versionInsert);
        assertThat(itemDelete).isGreaterThan(itemInsert);
        assertThat(seenInsert).isGreaterThan(itemDelete);
        assertThat(scopeInsert).isGreaterThan(seenInsert);
        assertThat(scopeDelete).isGreaterThan(scopeInsert);
        assertThat(transactionEnd).isGreaterThan(scopeDelete);
        assertThat(migration.substring(transactionStart, transactionEnd)).doesNotContain("TEMPORARY TABLE");
    }

    private static boolean holds(JsonNode values) {
        for (JsonNode value : values) {
            if (CODE.equals(value.asText())) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> pairs(String sql) {
        Set<String> result = new HashSet<>();
        Matcher matcher = PACK_PERMISSION.matcher(sql);
        while (matcher.find()) {
            result.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }
        return result;
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = OrganizationGitPermissionsMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static String readMigration() throws IOException {
        try (InputStream in = OrganizationGitPermissionsMigrationTest.class.getResourceAsStream(
                "/db/migration/V210__organization_git_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
