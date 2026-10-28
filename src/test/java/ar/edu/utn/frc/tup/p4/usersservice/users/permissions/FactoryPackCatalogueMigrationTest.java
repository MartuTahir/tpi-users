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

class FactoryPackCatalogueMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile(
            "\\('([A-Z_]+)', '(ORGANIZATION|PLATFORM)', '([^']+)'\\)");

    @Test
    void migrationContainsExactlyTheNewCataloguePermissionsForEachFactoryPack() throws IOException {
        JsonNode matrix;
        try (InputStream resource = getClass().getResourceAsStream(
                "/permission-catalog/factory-packs-compose-matrix-v182.json")) {
            matrix = new ObjectMapper().readTree(resource);
        }

        Set<String> expected = new HashSet<>();
        matrix.path("added_permissions").fields().forEachRemaining(pack -> {
            String holderKind = pack.getKey().equals("PLATFORM_SUPER_ADMIN") ? "PLATFORM" : "ORGANIZATION";
            pack.getValue().forEach(code -> expected.add(pack.getKey() + "|" + holderKind + "|" + code.asText()));
        });

        String migration = readMigration();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        Set<String> actual = new HashSet<>();
        while (matcher.find()) {
            actual.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(migration).contains(
                "DROP TEMPORARY TABLE IF EXISTS users_pack_permissions_to_add",
                "PRIMARY KEY (pack_key, permission_code)",
                "pack.kind = 'SYSTEM'",
                "pack.organization_id IS NULL",
                "pack.deleted_at IS NULL",
                "expected.holder_kind = pack.holder_kind",
                "LEFT JOIN permission_pack_items AS item",
                "item.pack_id IS NULL",
                "INSERT IGNORE INTO permission_pack_items",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration).contains("SELECT DISTINCT assignment.user_id");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static String readMigration() throws IOException {
        try (InputStream migration = getClassResource("/db/migration/V182__add_course_and_sandbox_factory_pack_permissions.sql")) {
            return new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static InputStream getClassResource(String path) {
        return FactoryPackCatalogueMigrationTest.class.getResourceAsStream(path);
    }
}
