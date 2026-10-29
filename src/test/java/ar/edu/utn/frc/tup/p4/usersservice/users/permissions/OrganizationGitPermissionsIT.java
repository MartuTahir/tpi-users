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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Git write transition over a real MySQL: pack upgrade, empty database,
 * two organizations, access versions, inert platform grants, active denials and
 * the in-place M2M scope recipe.
 */
class OrganizationGitPermissionsIT extends AbstractIntegrationTest {

    private static final String CODE = "backoffice.git.write";
    private static final String OLD_SCOPE = "backoffice.git.global-repository.read";
    private static final String NEW_SCOPE = "backoffice.git.organization-repository.read";

    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private EffectivePermissionService effective;
    @Autowired private AccessVersionService versions;
    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private PermissionPackRepository packs;
    @Autowired private UserPermissionGrantRepository grants;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    @Test
    void aFreshSeedPutsTheGitWriteInBothAdministratorPacksOnly() {
        seeder.seed();

        assertThat(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ADMIN").orElseThrow()
                .getPermissions()).contains(CODE);
        assertThat(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ORG_ADMIN").orElseThrow()
                .getPermissions()).contains(CODE);
        assertThat(packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("PLATFORM_SUPER_ADMIN").orElseThrow()
                .getPermissions()).doesNotContain(CODE);
    }

    @Test
    void theRealV210UpgradeMovesThePairAndAdvancesTheAffectedVersionsOnce() throws Exception {
        seeder.seed();
        PermissionPack adminPack = pack("ADMIN");
        PermissionPack orgAdminPack = pack("ORG_ADMIN");
        PermissionPack platformPack = pack("PLATFORM_SUPER_ADMIN");

        UUID organization = organization();
        UUID admin = account(organization, Role.ADMIN);
        initial.forRole(admin, Role.ADMIN);
        UUID platform = account(null, Role.ADMIN);
        initial.give(platform, FactoryPack.PLATFORM_SUPER_ADMIN);
        UUID unaffected = account(organization, Role.PROFESSOR);
        initial.forRole(unaffected, Role.PROFESSOR);

        simulatePreV210(adminPack, orgAdminPack, platformPack);
        try {
            assertThat(holds(adminPack, CODE)).isFalse();
            assertThat(holds(platformPack, CODE)).isTrue();
            assertThat(effective.snapshot(admin).orElseThrow().permissions()).doesNotContain(CODE);

            long adminVersion = versions.current(admin);
            long platformVersion = versions.current(platform);
            long unaffectedVersion = versions.current(unaffected);
            runV210();

            assertThat(holds(adminPack, CODE)).isTrue();
            assertThat(holds(orgAdminPack, CODE)).isTrue();
            assertThat(holds(platformPack, CODE)).isFalse();
            assertThat(effective.snapshot(admin).orElseThrow().permissions()).contains(CODE);
            assertThat(versions.current(admin)).isEqualTo(adminVersion + 1);
            assertThat(versions.current(platform)).isEqualTo(platformVersion + 1);
            assertThat(versions.current(unaffected)).isEqualTo(unaffectedVersion);

            runV210();

            assertThat(versions.current(admin)).isEqualTo(adminVersion + 1);
            assertThat(versions.current(platform)).isEqualTo(platformVersion + 1);
        } finally {
            restorePostV210State();
        }
    }

    @Test
    void twoOrganizationAdministratorsGetTheCodeInTheirOwnSnapshot() {
        seeder.seed();
        UUID organizationA = organization();
        UUID organizationB = organization();
        UUID adminA = account(organizationA, Role.ADMIN);
        UUID orgAdminB = account(organizationB, Role.ADMIN);
        initial.forRole(adminA, Role.ADMIN);
        initial.give(orgAdminB, FactoryPack.ORG_ADMIN);

        assertThat(effective.snapshot(adminA).orElseThrow().permissions()).contains(CODE);
        assertThat(effective.snapshot(adminA).orElseThrow().organizationId()).isEqualTo(organizationA);
        assertThat(effective.snapshot(orgAdminB).orElseThrow().permissions()).contains(CODE);
        assertThat(effective.snapshot(orgAdminB).orElseThrow().organizationId()).isEqualTo(organizationB);

        for (Role role : new Role[] {Role.STUDENT, Role.PROFESSOR, Role.GESTOR}) {
            UUID other = account(organizationA, role);
            initial.forRole(other, role);
            assertThat(effective.snapshot(other).orElseThrow().permissions()).as(role.name()).doesNotContain(CODE);
        }
    }

    @Test
    void aDirectAllowOnAPlatformAccountRemainsStoredButGrantsNothingInstitutional() {
        seeder.seed();
        UUID platform = account(null, Role.ADMIN);
        initial.give(platform, FactoryPack.PLATFORM_SUPER_ADMIN);
        UserPermissionGrant allow = grants.saveAndFlush(UserPermissionGrant.of(platform, CODE,
                UserPermissionGrant.Effect.ALLOW, null, Instant.now()));

        assertThat(effective.snapshot(platform).orElseThrow().permissions()).doesNotContain(CODE);
        UserPermissionGrant stored = grants.findById(new UserPermissionGrant.Key(platform, CODE)).orElseThrow();
        assertThat(stored.getEffect()).isEqualTo(UserPermissionGrant.Effect.ALLOW);
        assertThat(stored.getUserId()).isEqualTo(platform);
        assertThat(allow.getUserId()).isEqualTo(platform);
    }

    @Test
    void anActiveDenyOnAnOrganizationAdministratorIsRespected() {
        seeder.seed();
        UUID organization = organization();
        UUID admin = account(organization, Role.ADMIN);
        initial.forRole(admin, Role.ADMIN);
        assertThat(effective.snapshot(admin).orElseThrow().permissions()).contains(CODE);

        grants.saveAndFlush(UserPermissionGrant.of(admin, CODE,
                UserPermissionGrant.Effect.DENY, null, Instant.now()));

        assertThat(effective.snapshot(admin).orElseThrow().permissions()).doesNotContain(CODE);
    }

    @Test
    @Transactional
    void theM2mRecipeRenamesTheGrantInPlaceAndIsIdempotent() {
        String clientId = "organization-git-" + UUID.randomUUID();
        UUID client = UUID.randomUUID();
        String secretHash = "$2a$12$fixturehashfixturehashfixturehashfixturehashfixtureha";
        jdbc.update("INSERT INTO service_clients (id, client_id, secret_hash, created_at, updated_at) "
                        + "VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                client.toString(), clientId, secretHash);
        jdbc.update("INSERT INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                client.toString(), OLD_SCOPE);
        jdbc.update("INSERT INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                client.toString(), "users.authz.read");
        jdbc.update("INSERT INTO service_client_token_types (service_client_id, token_type) VALUES (?, ?)",
                client.toString(), "client_credentials");

        String untouchedClientId = "organization-git-untouched-" + UUID.randomUUID();
        UUID untouchedClient = UUID.randomUUID();
        jdbc.update("INSERT INTO service_clients (id, client_id, secret_hash, created_at, updated_at) "
                        + "VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                untouchedClient.toString(), untouchedClientId, secretHash);
        jdbc.update("INSERT INTO service_client_scopes (service_client_id, scope) VALUES (?, ?)",
                untouchedClient.toString(), "users.authz.read");

        applyScopeRecipe();
        applyScopeRecipe();

        assertThat(scopes(client)).containsExactlyInAnyOrder(NEW_SCOPE, "users.authz.read");
        assertThat(scopes(untouchedClient)).containsExactly("users.authz.read");
        assertThat(jdbc.queryForObject("SELECT secret_hash FROM service_clients WHERE id = ?",
                String.class, client.toString())).isEqualTo(secretHash);
        assertThat(jdbc.queryForObject("SELECT client_id FROM service_clients WHERE id = ?",
                String.class, client.toString())).isEqualTo(clientId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_clients WHERE client_id = ?",
                Integer.class, clientId)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT token_type FROM service_client_token_types WHERE service_client_id = ?",
                String.class, client.toString())).containsExactly("client_credentials");
    }

    private PermissionPack pack(String key) {
        return packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(key).orElseThrow();
    }

    private UUID organization() {
        String slug = "e" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.save(Organization.create(slug, "Org " + slug)).getId();
    }

    private UUID account(UUID organization, Role role) {
        User user = User.createForOrganization(organization, "Test", "Account",
                "e-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        user.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }

    private void simulatePreV210(PermissionPack admin, PermissionPack orgAdmin, PermissionPack platform) {
        removeItem(admin, CODE);
        removeItem(orgAdmin, CODE);
        addItem(platform, CODE);
    }

    private void restorePostV210State() {
        addItem(pack("ADMIN"), CODE);
        addItem(pack("ORG_ADMIN"), CODE);
        removeItem(pack("PLATFORM_SUPER_ADMIN"), CODE);
    }

    private void removeItem(PermissionPack pack, String code) {
        jdbc.update("DELETE FROM permission_pack_items WHERE pack_id = ? AND permission_code = ?",
                pack.getId().toString(), code);
    }

    private void addItem(PermissionPack pack, String code) {
        jdbc.update("INSERT IGNORE INTO permission_pack_items (pack_id, permission_code) VALUES (?, ?)",
                pack.getId().toString(), code);
    }

    private boolean holds(PermissionPack pack, String code) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM permission_pack_items "
                + "WHERE pack_id = ? AND permission_code = ?", Integer.class, pack.getId().toString(), code);
        return count != null && count == 1;
    }

    private void runV210() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V210__organization_git_permissions.sql"));
        }
    }

    private void applyScopeRecipe() {
        jdbc.update("INSERT IGNORE INTO service_client_scopes (service_client_id, scope) "
                + "SELECT service_client_id, ? FROM service_client_scopes WHERE scope = ?", NEW_SCOPE, OLD_SCOPE);
        jdbc.update("DELETE FROM service_client_scopes WHERE scope = ?", OLD_SCOPE);
    }

    private Set<String> scopes(UUID client) {
        return Set.copyOf(jdbc.queryForList("SELECT scope FROM service_client_scopes WHERE service_client_id = ?",
                String.class, client.toString()));
    }
}
