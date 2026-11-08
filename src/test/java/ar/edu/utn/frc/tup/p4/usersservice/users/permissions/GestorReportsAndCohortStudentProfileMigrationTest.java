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

class GestorReportsAndCohortStudentProfileMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedAfterV221() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v221.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix.json");
        Set<String> expectedAdded = new HashSet<>();
        Set<String> expectedRemoved = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = codes(previous.path("packs").path(pack.getKey()));
            Set<String> after = codes(pack.getValue());
            Set<String> added = new HashSet<>(after);
            added.removeAll(before);
            added.forEach(code -> expectedAdded.add(pack.getKey() + "|ORGANIZATION|" + code));
            before.removeAll(after);
            before.forEach(code -> expectedRemoved.add(pack.getKey() + "|" + code));
        });

        String migration = readMigration();
        Set<String> added = new HashSet<>();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        while (matcher.find()) {
            added.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(added).containsExactlyInAnyOrderElementsOf(expectedAdded)
                .containsExactlyInAnyOrder("GESTOR|ORGANIZATION|backoffice.reports.read",
                        "PROFESSOR|ORGANIZATION|users.cohort-student-profile.read");
        assertThat(expectedRemoved).isEmpty();
        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "pack.organization_id IS NULL",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration).doesNotContain("organization_pack_override_items", "user_permission_grants");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    @Test
    void gestorReadsReportsButNotTheOrganizationWideOnesAndProfessorKeepsFullProfileOut() {
        assertThat(FactoryPack.GESTOR.permissions()).contains("backoffice.reports.read", "backoffice.reports.write")
                .doesNotContain("backoffice.org-reports.read", "users.full-profile.read",
                        "users.cohort-student-profile.read");
        assertThat(FactoryPack.PROFESSOR.permissions()).contains("users.cohort-student-profile.read")
                .doesNotContain("users.full-profile.read");
        assertThat(FactoryPack.ADMIN.permissions()).doesNotContain("users.cohort-student-profile.read");
    }

    @Test
    void factoryPacksMatchTheMatrixSnapshot() throws IOException {
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix.json");
        for (FactoryPack pack : FactoryPack.values()) {
            assertThat(pack.permissions()).containsExactlyInAnyOrderElementsOf(
                    codes(current.path("packs").path(pack.name())));
        }
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = GestorReportsAndCohortStudentProfileMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = GestorReportsAndCohortStudentProfileMigrationTest.class.getResourceAsStream(
                "/db/migration/V222__gestor_reports_read_and_professor_cohort_student_profile.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
