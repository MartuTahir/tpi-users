package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** V216 over a real MySQL: names that repeat before the unique index exists. */
class UniquePackNamesMigrationIT extends AbstractIntegrationTest {

    private static final String DROP_INDEX = "ALTER TABLE permission_packs "
            + "DROP INDEX uq_permission_packs_active_name, DROP COLUMN active_name";

    @Autowired private OrganizationRepository organizations;
    @Autowired private PermissionPackRepository packs;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void theOldestPackKeepsARepeatedNameAndOnlyLivePacksOfTheSameScopeChange() throws Exception {
        UUID organization = organization();
        UUID otherOrganization = organization();
        Instant start = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbc.execute(DROP_INDEX);
        try {
            UUID oldest = pack(organization, "Tutors", start);
            UUID middle = pack(organization, "TUTORS", start.plusSeconds(1));
            UUID newest = pack(organization, "tutors", start.plusSeconds(2));
            UUID alone = pack(otherOrganization, "Tutors", start);
            UUID deleted = deletedPack(organization, "Tutors", start.plusSeconds(3));

            runV216();

            assertThat(name(oldest)).isEqualTo("Tutors");
            assertThat(name(middle)).isEqualTo(renamed("TUTORS", middle));
            assertThat(name(newest)).isEqualTo(renamed("tutors", newest));
            assertThat(name(alone)).isEqualTo("Tutors");
            assertThat(name(deleted)).isEqualTo("Tutors");
        } finally {
            restoreIndex();
        }
    }

    @Test
    void aRenamedPackNeverTakesANameThatAlreadyExists() throws Exception {
        UUID organization = organization();
        Instant start = Instant.now().minus(1, ChronoUnit.DAYS);
        String longest = "x".repeat(120);
        jdbc.execute(DROP_INDEX);
        try {
            UUID first = pack(organization, "Tutor", start);
            UUID second = pack(organization, "Tutor", start.plusSeconds(1));
            UUID taken = pack(organization, "Tutor (2)", start.plusSeconds(2));
            pack(organization, longest, start);
            UUID longestCopy = pack(organization, longest, start.plusSeconds(1));

            runV216();

            assertThat(name(first)).isEqualTo("Tutor");
            assertThat(name(second)).isEqualTo(renamed("Tutor", second));
            assertThat(name(taken)).isEqualTo("Tutor (2)");
            assertThat(name(longestCopy)).hasSize(120).endsWith(" (" + longestCopy.toString().substring(0, 8) + ")");
            assertThat(nameIndexColumns()).isPositive();
        } finally {
            restoreIndex();
        }
    }

    private static String renamed(String name, UUID pack) {
        return name + " (" + pack.toString().substring(0, 8) + ")";
    }

    private UUID organization() {
        String slug = "m" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.save(Organization.create(slug, "Org " + slug)).getId();
    }

    private UUID pack(UUID organization, String name, Instant createdAt) {
        return packs.saveAndFlush(PermissionPack.custom(organization, "key-" + UUID.randomUUID(), name, Set.of(),
                null, null, createdAt)).getId();
    }

    private UUID deletedPack(UUID organization, String name, Instant createdAt) {
        PermissionPack pack = packs.findById(pack(organization, name, createdAt)).orElseThrow();
        pack.delete(createdAt);
        return packs.saveAndFlush(pack).getId();
    }

    private String name(UUID pack) {
        return packs.findById(pack).orElseThrow().getName();
    }

    private void runV216() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             InputStream in = getClass().getResourceAsStream(
                     "/db/migration/V216__unique_permission_pack_names.sql")) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(in.readAllBytes()));
        }
    }

    // A failed run must not leave the shared database without the index the other tests rely on.
    private void restoreIndex() {
        if (nameIndexColumns() == 0) {
            jdbc.update("DELETE FROM permission_packs WHERE pack_key LIKE 'key-%'");
            jdbc.execute("ALTER TABLE permission_packs "
                    + "ADD COLUMN active_name VARCHAR(120) GENERATED ALWAYS AS "
                    + "(IF(deleted_at IS NULL, name, NULL)) STORED, "
                    + "ADD UNIQUE KEY uq_permission_packs_active_name (scope_key, active_name)");
        }
    }

    private int nameIndexColumns() {
        Integer columns = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = 'permission_packs' "
                + "AND index_name = 'uq_permission_packs_active_name'", Integer.class);
        return columns == null ? 0 : columns;
    }
}
