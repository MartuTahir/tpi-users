package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class RoadmapBadgeReadMigrationTest {

    @Test
    void grantsTheDevelopBadgeReadRoleToTheProfessorSystemPack() throws IOException {
        String migration;
        try (var input = getClass().getResourceAsStream(
                "/db/migration/V207__cat17_roadmap_badge_read_professor.sql")) {
            assertThat(input).as("V207 migration resource").isNotNull();
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(migration).contains("VALUES ('PROFESSOR', 'ORGANIZATION', 'roadmap.badge.read')");
        assertThat(migration).contains("pack.kind = 'SYSTEM'")
                .contains("account_access_versions")
                .contains("INSERT IGNORE INTO permission_pack_items");
        assertThat(migration).doesNotContain("DELETE FROM permission_pack_items");
    }
}
