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

class ServiceRoleOnlyCodesMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedAfterV198() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v198.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v200.json");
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
                "STUDENT|ORGANIZATION|notifications.chat.use",
                "STUDENT|ORGANIZATION|roadmap.progress.self",
                "PROFESSOR|ORGANIZATION|notifications.chat.use",
                "PROFESSOR|ORGANIZATION|notifications.external-group.manage",
                "PROFESSOR|ORGANIZATION|notifications.teacher-panel.read",
                "PROFESSOR|ORGANIZATION|sandbox.execution.read",
                "PROFESSOR|ORGANIZATION|sandbox.execution.regrade",
                "PROFESSOR|ORGANIZATION|sandbox.statistics.read",
                "ADMIN|ORGANIZATION|backoffice.overview.read",
                "ADMIN|ORGANIZATION|engine-challenge.grade-revision.admin",
                "ADMIN|ORGANIZATION|notifications.dead-letter.manage",
                "ADMIN|ORGANIZATION|notifications.external-group.manage",
                "ADMIN|ORGANIZATION|notifications.teacher-panel.read",
                "ADMIN|ORGANIZATION|roadmap.graph.rebuild",
                "ADMIN|ORGANIZATION|sandbox.execution.read",
                "ADMIN|ORGANIZATION|sandbox.execution.regrade",
                "ORG_ADMIN|ORGANIZATION|backoffice.overview.read",
                "ORG_ADMIN|ORGANIZATION|engine-challenge.grade-revision.admin",
                "ORG_ADMIN|ORGANIZATION|notifications.dead-letter.manage",
                "ORG_ADMIN|ORGANIZATION|notifications.external-group.manage",
                "ORG_ADMIN|ORGANIZATION|notifications.teacher-panel.read",
                "ORG_ADMIN|ORGANIZATION|roadmap.graph.rebuild",
                "ORG_ADMIN|ORGANIZATION|sandbox.execution.read",
                "ORG_ADMIN|ORGANIZATION|sandbox.execution.regrade")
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
        try (InputStream in = ServiceRoleOnlyCodesMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = ServiceRoleOnlyCodesMigrationTest.class.getResourceAsStream(
                "/db/migration/V199__roadmap_sandbox_notifications_engine_backoffice_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
