package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.LegalAdminController;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LegalSettingsService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Terms and conditions are platform-wide, so the permissions that manage them are held by the platform
 * super administrator only. With {@code authz.mode=on} an endpoint is allowed only to the holder of its
 * permission regardless of {@code legacyRoles}, so an organization administrator is denied exactly when no
 * organization pack carries the permission.
 */
class LegalTermsPlatformOnlyTest {

    private static final Set<String> LEGAL_TERMS = Set.of("users.legal-terms.read", "users.legal-terms.write");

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

    /**
     * {@code @RequirePermission} answers by role while {@code authz.mode} is {@code off} or {@code shadow},
     * so each endpoint must also stop at the platform check before it reaches any service.
     */
    @Test
    void everyEndpointStopsAtThePlatformCheckBeforeTouchingAnyService() throws IllegalAccessException {
        TermsVersionService versions = mock(TermsVersionService.class);
        LegalSettingsService settings = mock(LegalSettingsService.class);
        TermsAuditQueryService audit = mock(TermsAuditQueryService.class);
        PlatformPermissionCheck platformOnly = mock(PlatformPermissionCheck.class);
        when(platformOnly.require(anyString())).thenThrow(ApiException.accessDenied());
        LegalAdminController controller = new LegalAdminController(versions, settings, audit, platformOnly);

        int endpoints = 0;
        for (Method method : LegalAdminController.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || !isEndpoint(method)) {
                continue;
            }
            endpoints++;
            try {
                method.invoke(controller, new Object[method.getParameterCount()]);
                throw new AssertionError(method.getName() + " ran without the platform check");
            } catch (InvocationTargetException e) {
                assertThat(e.getCause()).as(method.getName()).isInstanceOf(ApiException.class);
            }
        }

        assertThat(endpoints).isEqualTo(9);
        verifyNoInteractions(versions, settings, audit);
    }

    private static boolean isEndpoint(Method method) {
        for (var annotation : method.getAnnotations()) {
            if (annotation.annotationType().isAnnotationPresent(RequestMapping.class)) {
                return true;
            }
        }
        return false;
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
        JsonNode after = readJson("/permission-catalog/factory-packs-compose-matrix-v222.json").path("packs");

        for (String pack : new String[] {"ADMIN", "ORG_ADMIN"}) {
            Set<String> expected = textSet(before.path(pack));
            expected.removeAll(LEGAL_TERMS);
            assertThat(textSet(before.path(pack))).containsAll(LEGAL_TERMS);
            assertThat(textSet(after.path(pack))).isEqualTo(expected);
        }
        Set<String> platform = textSet(before.path("PLATFORM_SUPER_ADMIN"));
        platform.addAll(LEGAL_TERMS);
        assertThat(textSet(after.path("PLATFORM_SUPER_ADMIN"))).isEqualTo(platform);
        for (String pack : new String[] {"STUDENT", "PLATFORM_VIEWER"}) {
            assertThat(textSet(after.path(pack))).isEqualTo(textSet(before.path(pack)));
        }
        // V222 added one code to each of these two packs; nothing else moved.
        Set<String> professor = textSet(before.path("PROFESSOR"));
        professor.add("users.cohort-student-profile.read");
        assertThat(textSet(after.path("PROFESSOR"))).isEqualTo(professor);
        Set<String> gestor = textSet(before.path("GESTOR"));
        gestor.add("backoffice.reports.read");
        assertThat(textSet(after.path("GESTOR"))).isEqualTo(gestor);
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
    void migrationRecordsSeenPairsOnlyForAPlatformPackTheSeederAlreadyReconciled() throws IOException {
        String sql = readMigration();
        String seenInsert = sql.substring(sql.indexOf("INSERT IGNORE INTO permission_catalog_seen_codes"),
                sql.indexOf("COMMIT;"));

        assertThat(seenInsert).contains("WHERE EXISTS (SELECT 1 FROM permission_catalog_seen_codes AS known "
                + "WHERE known.pack_key = 'PLATFORM_SUPER_ADMIN')");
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
