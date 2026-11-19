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

class RoadmapCatalogueSyncMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsAndRemovesExactlyTheRoadmapCodesThatChangedAfterV208() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v208.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v209.json");
        Set<String> expectedAdded = new HashSet<>();
        Set<String> expectedRemoved = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = roadmapCodes(previous.path("packs").path(pack.getKey()));
            Set<String> after = roadmapCodes(pack.getValue());
            String holder = "PLATFORM_SUPER_ADMIN".equals(pack.getKey()) ? "|PLATFORM|" : "|ORGANIZATION|";
            after.stream().filter(code -> !before.contains(code))
                    .forEach(code -> expectedAdded.add(pack.getKey() + holder + code));
            before.stream().filter(code -> !after.contains(code))
                    .forEach(code -> expectedRemoved.add(pack.getKey() + holder + code));
        });

        String migration = readMigration();
        int removeStart = migration.indexOf("INSERT INTO users_roadmap_sync_pack_permissions_to_remove");
        assertThat(removeStart).isPositive();
        assertThat(pairs(migration.substring(0, removeStart))).containsExactlyInAnyOrderElementsOf(expectedAdded);
        assertThat(pairs(migration.substring(removeStart, migration.indexOf("DROP TEMPORARY TABLE IF EXISTS "
                + "users_roadmap_sync_affected_users"))))
                .containsExactlyInAnyOrderElementsOf(expectedRemoved);
        assertThat(expectedAdded).isNotEmpty();
        assertThat(expectedRemoved).isNotEmpty();
    }

    @Test
    void migrationOnlyTouchesSystemPacksAndAdvancesAccessVersionsBeforeChangingItems() throws IOException {
        String migration = readMigration();

        assertThat(migration).contains("pack.kind = 'SYSTEM'", "pack.organization_id IS NULL",
                "ON DUPLICATE KEY UPDATE", "INSERT IGNORE INTO permission_pack_items");
        assertThat(migration).doesNotContain("organization_pack_override_items", "user_permission_grants");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static Set<String> roadmapCodes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> {
            if (value.asText().startsWith("roadmap.")) {
                result.add(value.asText());
            }
        });
        return result;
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
        try (InputStream in = RoadmapCatalogueSyncMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static String readMigration() throws IOException {
        try (InputStream in = RoadmapCatalogueSyncMigrationTest.class.getResourceAsStream(
                "/db/migration/V209__roadmap_catalogue_sync_packs.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
