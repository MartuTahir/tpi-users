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

class ServiceFactoryPackMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationContainsExactlyThePermissionsAddedAfterV183() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v183.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v184.json");
        Set<String> expected = new HashSet<>();

        current.path("packs").fields().forEachRemaining(pack -> {
            String packKey = pack.getKey();
            String holder = packKey.equals("PLATFORM_SUPER_ADMIN") ? "PLATFORM" : "ORGANIZATION";
            Set<String> previousCodes = codes(previous.path("packs").path(packKey));
            Set<String> currentCodes = codes(pack.getValue());
            currentCodes.removeAll(previousCodes);
            currentCodes.forEach(code -> expected.add(packKey + "|" + holder + "|" + code));
        });

        String migration = readMigration();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        Set<String> actual = new HashSet<>();
        while (matcher.find()) {
            actual.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected).hasSize(89);
        assertThat(migration).contains(
                "DROP TEMPORARY TABLE IF EXISTS users_service_pack_permissions_to_add",
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "expected.holder_kind = pack.holder_kind",
                "pack.organization_id IS NULL",
                "pack.deleted_at IS NULL",
                "LEFT JOIN permission_pack_items AS item",
                "item.pack_id IS NULL",
                "SELECT DISTINCT assignment.user_id",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration).contains("'notifications.mail-log.read'")
                .doesNotContain("'notifications.mail.read'");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = ServiceFactoryPackMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = ServiceFactoryPackMigrationTest.class.getResourceAsStream(
                "/db/migration/V184__add_service_factory_pack_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
