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

class FactoryPackMatrixMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([^']+)'\\)");

    @Test
    void migrationContainsEveryMatrixPermissionMissingFromThePreviousFactoryPacks() throws IOException {
        JsonNode matrix;
        try (InputStream resource = FactoryPackMatrixMigrationTest.class.getResourceAsStream(
                "/permission-catalog/factory-packs-compose-matrix-v162.json")) {
            matrix = new ObjectMapper().readTree(resource);
        }

        Set<String> expected = new HashSet<>();
        matrix.path("packs").fields().forEachRemaining(pack -> {
            Set<String> oldPermissions = new HashSet<>();
            matrix.path("previous_factory_packs").path(pack.getKey())
                    .forEach(code -> oldPermissions.add(code.asText()));
            pack.getValue().forEach(code -> {
                if (!oldPermissions.contains(code.asText())) {
                    expected.add(pack.getKey() + "|" + code.asText());
                }
            });
        });

        String migration = readMigration();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        Set<String> actual = new HashSet<>();
        while (matcher.find()) {
            actual.add(matcher.group(1) + "|" + matcher.group(2));
        }

        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(migration).contains(
                "DROP TEMPORARY TABLE IF EXISTS users_pack_permissions_to_add",
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "pack.holder_kind = 'ORGANIZATION'",
                "pack.organization_id IS NULL",
                "pack.deleted_at IS NULL",
                "LEFT JOIN permission_pack_items AS item",
                "item.pack_id IS NULL",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static String readMigration() throws IOException {
        try (InputStream migration = FactoryPackMatrixMigrationTest.class.getResourceAsStream(
                "/db/migration/V179__align_factory_packs_with_package_matrix.sql")) {
            return new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
