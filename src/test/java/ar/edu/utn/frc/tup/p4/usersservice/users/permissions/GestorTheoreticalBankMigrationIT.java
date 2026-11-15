package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** V235 over a real MySQL: the GESTOR pack, the effective snapshot and the access versions. */
class GestorTheoreticalBankMigrationIT extends AbstractIntegrationTest {

    private static final List<String> BANK = List.of(
            "theoretical-challenge.item.read", "theoretical-challenge.item.write",
            "theoretical-challenge.item.export", "theoretical-challenge.marketplace.read",
            "theoretical-challenge.marketplace.write");
    private static final String READ = "theoretical-challenge.item.read";
    private static final String WRITE = "theoretical-challenge.item.write";

    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private EffectivePermissionService effective;
    @Autowired private AccessVersionService versions;
    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private PermissionPackRepository packs;
    @Autowired private UserPermissionGrantRepository grants;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void anExistingGestorPackGainsTheBankAndItsHoldersReceiveANewSnapshotVersionOnce() throws Exception {
        seeder.seed();
        UUID organization = organization();
        UUID gestor = account(organization, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);
        UUID professor = account(organization, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);
        UUID student = account(organization, Role.STUDENT);
        initial.forRole(student, Role.STUDENT);

        removeBankFromGestor();
        try {
            assertThat(effective.snapshot(gestor).orElseThrow().permissions()).doesNotContain(READ);
            long gestorVersion = versions.current(gestor);
            long professorVersion = versions.current(professor);
            long studentVersion = versions.current(student);
            Set<String> professorBefore = effective.snapshot(professor).orElseThrow().permissions();

            runMigration();

            assertThat(effective.snapshot(gestor).orElseThrow().permissions()).containsAll(BANK);
            assertThat(versions.current(gestor)).isEqualTo(gestorVersion + 1);
            assertThat(versions.current(professor)).isEqualTo(professorVersion);
            assertThat(versions.current(student)).isEqualTo(studentVersion);
            assertThat(effective.snapshot(professor).orElseThrow().permissions()).isEqualTo(professorBefore);
            assertThat(effective.snapshot(student).orElseThrow().permissions()).doesNotContain(READ);

            runMigration();

            assertThat(versions.current(gestor)).isEqualTo(gestorVersion + 1);
        } finally {
            addBankToGestor();
        }
    }

    @Test
    void aCodeAnAdministratorRemovedFromThePackStaysRemovedWhileTheOthersAreGranted() throws Exception {
        seeder.seed();
        UUID organization = organization();
        UUID gestor = account(organization, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);

        removeBankFromGestor();
        markSeen(WRITE);
        try {
            long version = versions.current(gestor);

            runMigration();

            assertThat(holds(WRITE)).isFalse();
            BANK.stream().filter(code -> !code.equals(WRITE)).forEach(code -> assertThat(holds(code)).as(code).isTrue());
            Set<String> permissions = effective.snapshot(gestor).orElseThrow().permissions();
            assertThat(permissions).doesNotContain(WRITE).contains(READ);
            assertThat(versions.current(gestor)).isEqualTo(version + 1);
        } finally {
            addBankToGestor();
        }
    }

    @Test
    void whenEveryPairWasAlreadyConsideredNothingIsGrantedAndNoVersionMoves() throws Exception {
        seeder.seed();
        UUID organization = organization();
        UUID gestor = account(organization, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);

        removeBankFromGestor();
        BANK.forEach(this::markSeen);
        try {
            long version = versions.current(gestor);

            runMigration();

            BANK.forEach(code -> assertThat(holds(code)).as(code).isFalse());
            assertThat(versions.current(gestor)).isEqualTo(version);
        } finally {
            addBankToGestor();
        }
    }

    @Test
    void anExplicitDenialAndACustomPackKeepTheirOwnSets() throws Exception {
        seeder.seed();
        UUID organization = organization();
        UUID gestor = account(organization, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);
        grants.saveAndFlush(UserPermissionGrant.of(gestor, READ, UserPermissionGrant.Effect.DENY, null,
                Instant.now()));
        PermissionPack custom = packs.saveAndFlush(PermissionPack.custom(organization,
                "CUSTOM" + UUID.randomUUID().toString().substring(0, 8), "Custom pack",
                Set.of("users.directory.read"), null, null, Instant.now()));

        removeBankFromGestor();
        try {
            runMigration();

            assertThat(effective.snapshot(gestor).orElseThrow().permissions()).doesNotContain(READ);
            assertThat(grants.findById(new UserPermissionGrant.Key(gestor, READ))).isPresent();
            assertThat(holdsAny(custom.getId())).isFalse();
        } finally {
            addBankToGestor();
            jdbc.update("DELETE FROM permission_pack_items WHERE pack_id = ?", custom.getId().toString());
            jdbc.update("DELETE FROM permission_packs WHERE id = ?", custom.getId().toString());
        }
    }

    private PermissionPack gestorPack() {
        return packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("GESTOR").orElseThrow();
    }

    // The state before V235 on a deployed database: the pack lacks the codes and nobody has considered the pairs.
    private void removeBankFromGestor() {
        String pack = gestorPack().getId().toString();
        BANK.forEach(code -> {
            jdbc.update("DELETE FROM permission_pack_items WHERE pack_id = ? AND permission_code = ?", pack, code);
            jdbc.update("DELETE FROM permission_catalog_seen_codes WHERE pack_key = 'GESTOR' AND permission_code = ?",
                    code);
        });
    }

    // The state the seeder leaves: the pack holds the codes and every pair has been seen.
    private void addBankToGestor() {
        String pack = gestorPack().getId().toString();
        BANK.forEach(code -> {
            jdbc.update("INSERT IGNORE INTO permission_pack_items (pack_id, permission_code) VALUES (?, ?)",
                    pack, code);
            markSeen(code);
        });
    }

    // What BasePackAdministration.remove records when a platform administrator removes a code from the pack.
    private void markSeen(String code) {
        jdbc.update("INSERT IGNORE INTO permission_catalog_seen_codes (pack_key, permission_code, first_seen_at) "
                + "VALUES ('GESTOR', ?, UTC_TIMESTAMP(6))", code);
    }

    private boolean holds(String code) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM permission_pack_items "
                + "WHERE pack_id = ? AND permission_code = ?", Integer.class,
                gestorPack().getId().toString(), code);
        return count != null && count == 1;
    }

    private boolean holdsAny(UUID packId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM permission_pack_items "
                + "WHERE pack_id = ? AND permission_code LIKE 'theoretical-challenge.%'",
                Integer.class, packId.toString());
        return count != null && count > 0;
    }

    private UUID organization() {
        String slug = "g" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.save(Organization.create(slug, "Org " + slug)).getId();
    }

    private UUID account(UUID organization, Role role) {
        User user = User.createForOrganization(organization, "Test", "Account",
                "g-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        user.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private void runMigration() throws Exception {
        String script;
        try (InputStream in = GestorTheoreticalBankMigrationIT.class.getResourceAsStream(
                "/db/migration/V235__gestor_theoretical_question_bank_permissions.sql")) {
            script = new String(readAll(in), StandardCharsets.UTF_8);
        }
        // A physical connection: the temporary tables of the script live and die with it.
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        return in.readAllBytes();
    }
}
