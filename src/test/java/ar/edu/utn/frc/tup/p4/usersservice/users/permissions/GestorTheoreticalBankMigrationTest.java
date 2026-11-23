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

class GestorTheoreticalBankMigrationTest {

    private static final String[] BANK = {
        "theoretical-challenge.item.read", "theoretical-challenge.item.write",
        "theoretical-challenge.item.export", "theoretical-challenge.marketplace.read",
        "theoretical-challenge.marketplace.write"};

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedAfterV222() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v222.json");
        // Matrix as of V248, before FactoryPack granted the admin course-service scopes (no migration).
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v248.json");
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
                .containsExactlyInAnyOrder(
                        "GESTOR|ORGANIZATION|theoretical-challenge.item.export",
                        "GESTOR|ORGANIZATION|theoretical-challenge.item.read",
                        "GESTOR|ORGANIZATION|theoretical-challenge.item.write",
                        "GESTOR|ORGANIZATION|theoretical-challenge.marketplace.read",
                        "GESTOR|ORGANIZATION|theoretical-challenge.marketplace.write");
        assertThat(expectedRemoved).isEmpty();
        assertThat(migration).contains(
                "INSERT IGNORE INTO permission_pack_items",
                "pack.kind = 'SYSTEM'",
                "pack.organization_id IS NULL",
                "ON DUPLICATE KEY UPDATE");
        assertThat(migration).doesNotContain("organization_pack_override_items", "user_permission_grants");
        // An explicit removal is recorded as a seen pair: the bump and the insert share the same missing-and-unseen set.
        assertThat(migration).contains("LEFT JOIN permission_catalog_seen_codes AS seen", "AND seen.pack_key IS NULL",
                "FROM users_batch_eligible_pack_items");
        assertThat(migration.indexOf("INSERT INTO account_access_versions"))
                .isLessThan(migration.indexOf("INSERT IGNORE INTO permission_pack_items"));
    }

    @Test
    void gestorHoldsTheQuestionBankCodesAndProfessorKeepsItsOwn() {
        assertThat(FactoryPack.GESTOR.permissions()).contains(BANK);
        assertThat(FactoryPack.PROFESSOR.permissions()).contains(BANK);
    }

    @Test
    void theGrantStaysOffTheRolesThatNeverHeldTheBank() {
        assertThat(FactoryPack.STUDENT.permissions()).doesNotContain(BANK);
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).doesNotContain(BANK);
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = GestorTheoreticalBankMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = GestorTheoreticalBankMigrationTest.class.getResourceAsStream(
                "/db/migration/V235__gestor_theoretical_question_bank_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
