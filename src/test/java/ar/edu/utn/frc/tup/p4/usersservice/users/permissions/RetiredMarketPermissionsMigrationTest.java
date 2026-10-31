package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RetiredMarketPermissionsMigrationTest {

    private static final List<String> RETIRED = List.of("market.assigned-market.read", "market.offer-status.write");

    @Test
    void theCurrentMatrixDropsExactlyTheRetiredCodesFromTheEveryPackThatHeldThem() throws IOException {
        JsonNode previous = readJson("/permission-catalog/factory-packs-compose-matrix-v210.json");
        JsonNode current = readJson("/permission-catalog/factory-packs-compose-matrix.json");
        Set<String> removed = new HashSet<>();
        current.path("packs").fields().forEachRemaining(pack -> {
            Set<String> before = codes(previous.path("packs").path(pack.getKey()));
            Set<String> after = codes(pack.getValue());
            assertThat(after).as(pack.getKey()).isSubsetOf(before);
            before.stream().filter(code -> !after.contains(code)).forEach(code -> removed.add(code));
            assertThat(after).as(pack.getKey()).doesNotContainAnyElementsOf(RETIRED);
            assertThat(FactoryPack.valueOf(pack.getKey()).permissions())
                    .as(pack.getKey()).doesNotContainAnyElementsOf(RETIRED);
        });

        assertThat(removed).containsExactlyInAnyOrderElementsOf(RETIRED);
    }

    @Test
    void theMigrationDeletesTheRetiredCodesFromEveryTableThatStoresPermissionCodesInOneTransaction()
            throws IOException {
        String migration = readMigration();

        for (String code : RETIRED) {
            assertThat(migration).contains("'" + code + "'");
        }
        int transactionStart = migration.indexOf("START TRANSACTION;");
        int versionInsert = migration.indexOf("INSERT INTO account_access_versions");
        int itemDelete = migration.indexOf("DELETE FROM permission_pack_items");
        int grantDelete = migration.indexOf("DELETE FROM user_permission_grants");
        int overrideDelete = migration.indexOf("DELETE FROM organization_pack_override_items");
        int transactionEnd = migration.indexOf("COMMIT;");

        assertThat(transactionStart).isPositive();
        assertThat(versionInsert).isGreaterThan(transactionStart);
        assertThat(itemDelete).isGreaterThan(versionInsert);
        assertThat(grantDelete).isGreaterThan(itemDelete);
        assertThat(overrideDelete).isGreaterThan(grantDelete);
        assertThat(transactionEnd).isGreaterThan(overrideDelete);
        assertThat(migration.substring(transactionStart, transactionEnd)).doesNotContain("TEMPORARY TABLE");
    }

    private static Set<String> codes(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = RetiredMarketPermissionsMigrationTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static String readMigration() throws IOException {
        try (InputStream in = RetiredMarketPermissionsMigrationTest.class.getResourceAsStream(
                "/db/migration/V211__retire_market_assigned_market_and_offer_status_permissions.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
