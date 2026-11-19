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

class CourseFactoryPackMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationContainsExactlyThePermissionsAddedAfterV182() throws IOException {
        JsonNode snapshot = readJson("/permission-catalog/factory-packs-compose-matrix-v183.json");
        Set<String> expected = new HashSet<>();

        snapshot.path("added_permissions").fields().forEachRemaining(pack -> {
            String holder = pack.getKey().equals("PLATFORM_SUPER_ADMIN") ? "PLATFORM" : "ORGANIZATION";
            Set<String> previous = codes(snapshot.path("previous_factory_packs").path(pack.getKey()));
            Set<String> current = codes(snapshot.path("packs").path(pack.getKey()));
            Set<String> added = codes(pack.getValue());

            Set<String> delta = new HashSet<>(current);
            delta.removeAll(previous);
            assertThat(added).as("snapshot delta for %s", pack.getKey()).isEqualTo(delta);
            added.forEach(code -> expected.add(pack.getKey() + "|" + holder + "|" + code));
        });

        String migration = readMigration();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        Set<String> actual = new HashSet<>();
        while (matcher.find()) {
            actual.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected).hasSize(35);
        assertThat(migration).contains(
                "DROP TEMPORARY TABLE IF EXISTS users_course_pack_permissions_to_add",
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "expected.holder_kind = pack.holder_kind",
                "pack.organization_id IS NULL",
                "pack.deleted_at IS NULL",
                "LEFT JOIN permission_pack_items AS item",
                "item.pack_id IS NULL",
                "ON DUPLICATE KEY UPDATE",
                "SELECT DISTINCT assignment.user_id");
        assertThat(migration).doesNotContain("'course.enrollment.read'");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = CourseFactoryPackMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = CourseFactoryPackMigrationTest.class.getResourceAsStream(
                "/db/migration/V183__add_course_factory_pack_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
