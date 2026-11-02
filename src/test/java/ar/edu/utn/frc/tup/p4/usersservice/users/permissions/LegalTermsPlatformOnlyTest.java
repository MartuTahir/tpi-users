package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.LegalAdminController;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Terms and conditions are platform-wide, so the permissions that manage them are held by the platform
 * super administrator only. With {@code authz.mode=on} an endpoint is allowed only to the holder of its
 * permission regardless of {@code legacyRoles}, so an organization administrator is denied exactly when no
 * organization pack carries the permission.
 */
class LegalTermsPlatformOnlyTest {

    private static final Set<String> LEGAL_TERMS = Set.of("users.legal-terms.read", "users.legal-terms.write");

    @Test
    void legacyModesAlsoRequireAPlatformAdministrator() {
        PreAuthorize scope = LegalAdminController.class.getAnnotation(PreAuthorize.class);
        assertThat(scope.value()).contains("principal.isPerson()", "principal.organizationId() == null",
                "hasRole('ADMIN')", "@effectivePermissionService.snapshot(principal.id())",
                "permissions()?.contains('users.legal-terms.read') == true");
        assertThat(LegalAdminController.class.getAnnotation(RequirePermission.class).legacyRoles())
                .containsExactly("ADMIN");
        for (Method method : LegalAdminController.class.getDeclaredMethods()) {
            RequirePermission own = method.getAnnotation(RequirePermission.class);
            if (own != null) {
                assertThat(own.legacyRoles()).containsExactly("ADMIN");
            }
        }
        UUID userId = UUID.randomUUID();
        GatewayPrincipal organizationAdmin = new GatewayPrincipal("user", userId, null, null, UUID.randomUUID());
        GatewayPrincipal platformAdmin = new GatewayPrincipal("user", userId, null, null, null);
        assertThat(scopeAllows(scope, organizationAdmin, Set.of("ADMIN"), LEGAL_TERMS)).isFalse();
        assertThat(scopeAllows(scope, platformAdmin, Set.of("ADMIN"), LEGAL_TERMS)).isTrue();
        assertThat(scopeAllows(scope, platformAdmin, Set.of("ADMIN"), Set.of())).isFalse();
        assertThat(scopeAllows(scope, platformAdmin, Set.of("GESTOR"), LEGAL_TERMS)).isFalse();
        assertThat(scopeAllows(scope, new GatewayPrincipal("service", userId, null), Set.of("ADMIN"),
                LEGAL_TERMS)).isFalse();
    }

    private static boolean scopeAllows(PreAuthorize scope, GatewayPrincipal principal, Set<String> roles,
                                       Set<String> permissions) {
        StandardEvaluationContext context = new StandardEvaluationContext(new GuardContext(principal, roles));
        context.setBeanResolver((evaluationContext, beanName) -> new PermissionSource(permissions));
        return Boolean.TRUE.equals(new SpelExpressionParser().parseExpression(scope.value()).getValue(
                context, Boolean.class));
    }

    /** Permission view used by the guard expression. */
    public record PermissionSource(Set<String> permissions) {
        public Optional<EffectivePermissionService.Snapshot> snapshot(UUID userId) {
            return Optional.of(new EffectivePermissionService.Snapshot(userId, null, 1, permissions));
        }
    }

    /** Minimal method-security context for the mode-independent platform guard. */
    public record GuardContext(GatewayPrincipal principal, Set<String> roles) {
        public boolean hasRole(String role) {
            return roles.contains(role);
        }
    }

    @Test
    void everyPermissionTheLegalAdminEndpointsRequireIsHeldOnlyByThePlatformSuperAdministrator() {
        Set<String> required = new HashSet<>();
        String classLevel = LegalAdminController.class.getAnnotation(RequirePermission.class).value();
        required.add(classLevel);
        for (Method method : LegalAdminController.class.getDeclaredMethods()) {
            RequirePermission own = method.getAnnotation(RequirePermission.class);
            if (own != null && Modifier.isPublic(method.getModifiers())) {
                required.add(own.value());
            }
        }

        assertThat(required).isEqualTo(LEGAL_TERMS);
        for (FactoryPack pack : FactoryPack.values()) {
            if (pack.kind() == AccountKind.ORGANIZATION) {
                assertThat(pack.permissions()).as("organization pack %s", pack).doesNotContainAnyElementsOf(required);
            }
        }
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).containsAll(required);
        assertThat(FactoryPack.PLATFORM_VIEWER.permissions()).doesNotContainAnyElementsOf(required);
    }

    @Test
    void theCatalogueFixtureDeclaresBothCodesAsPlatformScopeForTheSuperAdministratorOnly() throws IOException {
        JsonNode catalogue = readJson("/permission-catalog/compose-catalogue.json");
        Set<String> seen = new HashSet<>();
        for (JsonNode entry : catalogue.path("permissions")) {
            if (LEGAL_TERMS.contains(entry.path("code").asText())) {
                seen.add(entry.path("code").asText());
                assertThat(entry.path("scope").asText()).isEqualTo("platform");
                assertThat(entry.path("default_packs")).extracting(JsonNode::asText)
                        .containsExactly("PLATFORM_SUPER_ADMIN");
            }
        }
        assertThat(seen).isEqualTo(LEGAL_TERMS);
    }

    @Test
    void theMatrixMovedExactlyTheTwoCodesFromTheOrganizationAdminsToThePlatformSuperAdministrator()
            throws IOException {
        JsonNode before = readJson("/permission-catalog/factory-packs-compose-matrix-v215.json").path("packs");
        JsonNode after = readJson("/permission-catalog/factory-packs-compose-matrix.json").path("packs");

        for (String pack : new String[] {"ADMIN", "ORG_ADMIN"}) {
            Set<String> expected = textSet(before.path(pack));
            expected.removeAll(LEGAL_TERMS);
            assertThat(textSet(before.path(pack))).containsAll(LEGAL_TERMS);
            assertThat(textSet(after.path(pack))).isEqualTo(expected);
        }
        Set<String> platform = textSet(before.path("PLATFORM_SUPER_ADMIN"));
        platform.addAll(LEGAL_TERMS);
        assertThat(textSet(after.path("PLATFORM_SUPER_ADMIN"))).isEqualTo(platform);
        for (String pack : new String[] {"STUDENT", "PROFESSOR", "GESTOR", "PLATFORM_VIEWER"}) {
            assertThat(textSet(after.path(pack))).isEqualTo(textSet(before.path(pack)));
        }
    }

    @Test
    void migrationDeletesFromEveryOrganizationPackAndInsertsOnlyIntoThePlatformSystemPack() throws IOException {
        String sql = readMigration();

        assertThat(sql).contains(
                "SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write'");
        assertThat(sql).contains("WHERE pack.holder_kind = 'ORGANIZATION'");
        assertThat(sql).contains("pack.pack_key = 'PLATFORM_SUPER_ADMIN' AND pack.holder_kind = 'PLATFORM'",
                "pack.kind = 'SYSTEM'", "pack.deleted_at IS NULL", "INSERT IGNORE INTO permission_pack_items",
                "INSERT IGNORE INTO permission_catalog_seen_codes");
        assertThat(sql).doesNotContain("ORG_ADMIN", "'ADMIN'", "PLATFORM_VIEWER", "user_permission_grants");
    }

    @Test
    void migrationRunsEveryRealTableChangeInOneTransactionAndBumpsAccessVersionsFirst() throws IOException {
        String sql = readMigration();
        int start = sql.indexOf("START TRANSACTION;");
        int end = sql.indexOf("COMMIT;");
        int versions = sql.indexOf("INSERT INTO account_access_versions");
        int insert = sql.indexOf("INSERT IGNORE INTO permission_pack_items");
        int delete = sql.indexOf("DELETE item");
        int seen = sql.indexOf("INSERT IGNORE INTO permission_catalog_seen_codes");

        assertThat(start).isPositive();
        assertThat(versions).isGreaterThan(start);
        assertThat(insert).isGreaterThan(versions);
        assertThat(delete).isGreaterThan(insert);
        assertThat(seen).isGreaterThan(delete);
        assertThat(end).isGreaterThan(seen);
        assertThat(sql.substring(start, end)).doesNotContain("TEMPORARY TABLE");
        assertThat(sql).contains("pack_key", "COLLATE=utf8mb4_0900_ai_ci", "user_id CHAR(36)");
        assertThat(sql).contains("WHERE EXISTS (SELECT 1 FROM permission_catalog_seen_codes "
                + "WHERE pack_key = 'PLATFORM_SUPER_ADMIN')");
        // MySQL cannot reopen a TEMPORARY table twice in one query (error 1137), and the first
        // statement reads the codes on both sides of a UNION: they stay an inline derived table.
        assertThat(sql).doesNotContain("users_legal_terms_codes");
    }

    private static Set<String> textSet(JsonNode values) {
        Set<String> result = new HashSet<>();
        values.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static JsonNode readJson(String path) throws IOException {
        try (InputStream in = LegalTermsPlatformOnlyTest.class.getResourceAsStream(path)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static String readMigration() throws IOException {
        try (InputStream in = LegalTermsPlatformOnlyTest.class.getResourceAsStream(
                "/db/migration/V217__legal_terms_platform_only.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
