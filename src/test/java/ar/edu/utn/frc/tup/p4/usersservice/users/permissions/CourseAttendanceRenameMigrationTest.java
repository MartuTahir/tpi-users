package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CourseAttendanceRenameMigrationTest {

    private static final String OLD_CODE = "course.attendance.read";
    private static final String NEW_CODE = "course.attendances.read";

    @Test
    void everyPackThatHeldTheOldCodeHoldsTheNewOneAndNothingElseChanges() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v197.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v198.json");
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> expected = codes(previous.path("packs").path(pack.getKey()));
            if (expected.remove(OLD_CODE)) {
                expected.add(NEW_CODE);
            }
            assertThat(codes(pack.getValue())).as(pack.getKey()).isEqualTo(expected);
        });
    }

    @Test
    void migrationRenamesTheCodeInEveryStoreAndAdvancesTheAccessVersions() throws IOException {
        String migration = readMigration();
        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "INSERT IGNORE INTO organization_pack_override_items",
                "INSERT INTO user_permission_grants",
                "DELETE FROM permission_pack_items",
                "DELETE FROM organization_pack_override_items",
                "DELETE FROM user_permission_grants",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = CourseAttendanceRenameMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = CourseAttendanceRenameMigrationTest.class.getResourceAsStream(
                "/db/migration/V198__rename_course_attendance_read_permission.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
