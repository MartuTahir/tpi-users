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

class RoleOnlyEndpointPermissionsMigrationTest {

    private static final Pattern PACK_PERMISSION = Pattern.compile("\\('([A-Z_]+)', '([A-Z]+)', '([^']+)'\\)");

    @Test
    void migrationAddsExactlyTheCodesAddedAfterV189() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v189.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix-v190.json");
        Set<String> expectedAdded = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = codes(previous.path("packs").path(pack.getKey()));
            Set<String> after = codes(pack.getValue());
            assertThat(after).containsAll(before);
            after.removeAll(before);
            after.forEach(code -> expectedAdded.add(pack.getKey() + "|ORGANIZATION|" + code));
        });

        String migration = readMigration();
        Set<String> added = new HashSet<>();
        Matcher matcher = PACK_PERMISSION.matcher(migration);
        while (matcher.find()) {
            added.add(matcher.group(1) + "|" + matcher.group(2) + "|" + matcher.group(3));
        }

        assertThat(added).hasSize(36).containsExactlyInAnyOrderElementsOf(expectedAdded);
        assertThat(added).contains(
                "STUDENT|ORGANIZATION|market.auction.bid",
                "STUDENT|ORGANIZATION|theoretical-challenge.telemetry.write",
                "GESTOR|ORGANIZATION|market.chest.write",
                "ADMIN|ORGANIZATION|theoretical-challenge.integrity.write",
                "ORG_ADMIN|ORGANIZATION|theoretical-challenge.item.export",
                "PROFESSOR|ORGANIZATION|practical-challenge.regrade.write");
        assertThat(added).noneMatch(entry -> entry.startsWith("PLATFORM_SUPER_ADMIN"));
        assertThat(added).noneMatch(entry -> entry.startsWith("STUDENT|") && entry.contains("practical-challenge."));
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

    @Test
    void factoryPacksMatchTheMatrixSnapshot() throws IOException {
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix.json");
        for (FactoryPack pack : FactoryPack.values()) {
            assertThat(pack.permissions()).containsExactlyInAnyOrderElementsOf(
                    codes(current.path("packs").path(pack.name())));
        }
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = RoleOnlyEndpointPermissionsMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static String readMigration() throws IOException {
        try (InputStream in = RoleOnlyEndpointPermissionsMigrationTest.class.getResourceAsStream(
                "/db/migration/V190__role_only_endpoint_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
