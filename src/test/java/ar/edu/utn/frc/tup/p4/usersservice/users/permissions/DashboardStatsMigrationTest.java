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

class DashboardStatsMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedBetweenV193AndV194() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v193.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v194.json");
        Set<String> expectedAdded = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = codes(previous.path("packs").path(pack.getKey()));
            Set<String> after = codes(pack.getValue());
            assertThat(after).containsAll(before);
            after.removeAll(before);
            String holder = "PLATFORM_SUPER_ADMIN".equals(pack.getKey()) ? "|PLATFORM|" : "|ORGANIZATION|";
            after.forEach(code -> expectedAdded.add(pack.getKey() + holder + code));
        });

        String migration = readMigration();
        Set<String> added = new HashSet<>();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        while (matcher.find()) {
            added.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(added).containsExactlyInAnyOrder(
                "PROFESSOR|ORGANIZATION|accounting.cohort-economy.read",
                "GESTOR|ORGANIZATION|accounting.cohort-economy.read",
                "GESTOR|ORGANIZATION|users.stats.read",
                "ADMIN|ORGANIZATION|accounting.cohort-economy.read",
                "ADMIN|ORGANIZATION|accounting.economy.read",
                "ADMIN|ORGANIZATION|users.stats.read",
                "ORG_ADMIN|ORGANIZATION|accounting.cohort-economy.read",
                "ORG_ADMIN|ORGANIZATION|accounting.economy.read",
                "ORG_ADMIN|ORGANIZATION|users.stats.read",
                "PLATFORM_SUPER_ADMIN|PLATFORM|platform.user-stats.read")
                .containsExactlyInAnyOrderElementsOf(expectedAdded);
        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "pack.organization_id IS NULL",
                "expected.pack_key = pack.pack_key",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration).doesNotContain("DELETE", "organization_pack_override_items", "user_permission_grants");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = DashboardStatsMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = DashboardStatsMigrationTest.class.getResourceAsStream(
                "/db/migration/V194__dashboard_stats_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
