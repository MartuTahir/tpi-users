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

class RoleParityMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedBetweenV196AndV197() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v196.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v197.json");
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
                "STUDENT|ORGANIZATION|course.surveys.respond",
                "PROFESSOR|ORGANIZATION|backoffice.reports.write",
                "PROFESSOR|ORGANIZATION|course.git-installation.write",
                "PROFESSOR|ORGANIZATION|course.institution.read",
                "PROFESSOR|ORGANIZATION|course.invitations.read",
                "PROFESSOR|ORGANIZATION|course.invitations.write",
                "PROFESSOR|ORGANIZATION|course.surveys.read",
                "GESTOR|ORGANIZATION|course.git-installation.write",
                "GESTOR|ORGANIZATION|course.institution.read",
                "GESTOR|ORGANIZATION|course.invitations.read",
                "GESTOR|ORGANIZATION|course.invitations.write",
                "GESTOR|ORGANIZATION|course.professor-invitation.write",
                "GESTOR|ORGANIZATION|course.surveys.read",
                "GESTOR|ORGANIZATION|course.surveys.write",
                "GESTOR|ORGANIZATION|llm.budget.write",
                "GESTOR|ORGANIZATION|llm.calibration.write",
                "GESTOR|ORGANIZATION|llm.golden-set.write",
                "GESTOR|ORGANIZATION|llm.provider-credential.write",
                "GESTOR|ORGANIZATION|llm.rag.write",
                "GESTOR|ORGANIZATION|llm.rubric.write",
                "GESTOR|ORGANIZATION|llm.skill.write",
                "ADMIN|ORGANIZATION|course.institution.read",
                "ADMIN|ORGANIZATION|course.invitations.read",
                "ADMIN|ORGANIZATION|course.surveys.read",
                "ADMIN|ORGANIZATION|course.surveys.write",
                "ORG_ADMIN|ORGANIZATION|course.institution.read",
                "ORG_ADMIN|ORGANIZATION|course.invitations.read",
                "ORG_ADMIN|ORGANIZATION|course.surveys.read",
                "ORG_ADMIN|ORGANIZATION|course.surveys.write")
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
        try (InputStream in = RoleParityMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = RoleParityMigrationTest.class.getResourceAsStream(
                "/db/migration/V197__role_parity_and_course_survey_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
