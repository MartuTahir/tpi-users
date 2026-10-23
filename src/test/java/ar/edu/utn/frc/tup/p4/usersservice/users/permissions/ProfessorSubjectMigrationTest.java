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

class ProfessorSubjectMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");
    private static final Pattern RETIRED = Pattern.compile("^\\s+\\('([a-z.-]+)'\\)[,;]?$", Pattern.MULTILINE);

    @Test
    void migrationContainsExactlyThePermissionsAddedAfterV184() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v184.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v186.json");
        Set<String> expectedAdded = new HashSet<>();
        Set<String> expectedRetired = new HashSet<>();

        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = codes(previous.path("packs").path(pack.getKey()));
            Set<String> after = codes(pack.getValue());
            Set<String> added = new HashSet<>(after);
            added.removeAll(before);
            added.forEach(code -> expectedAdded.add(pack.getKey() + "|ORGANIZATION|" + code));
            before.removeAll(after);
            expectedRetired.addAll(before);
        });

        String migration = readMigration();
        Set<String> added = new HashSet<>();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        while (matcher.find()) {
            added.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }
        Set<String> retired = new HashSet<>();
        Matcher retiredMatcher = RETIRED.matcher(migration);
        while (retiredMatcher.find()) {
            retired.add(retiredMatcher.group(1));
        }

        assertThat(added).containsExactlyInAnyOrderElementsOf(expectedAdded).hasSize(12);
        assertThat(retired).containsExactlyInAnyOrderElementsOf(expectedRetired)
                .containsExactlyInAnyOrder("notifications.appeals.resolve", "notifications.incident.write");
        assertThat(added).contains("PROFESSOR|ORGANIZATION|course.course-base.write");
        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "pack.organization_id IS NULL",
                "DELETE item FROM permission_pack_items",
                "DELETE override_item FROM organization_pack_override_items",
                "DELETE grant_row FROM user_permission_grants",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = ProfessorSubjectMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = ProfessorSubjectMigrationTest.class.getResourceAsStream(
                "/db/migration/V186__professor_subject_creation_and_notifications_codes.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
