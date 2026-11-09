package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each migrated endpoint keeps its develop role access through a permission
 * annotation and the matching FactoryPack assignment.
 */
class UsersRoleEquivalenceTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4.usersservice";

    private static final Set<String> PERSON_ROLES = Set.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN");

    /** Controller#method to its replacement permission. */
    static final Map<String, Set<String>> PERMISSION_OF = new TreeMap<>(Map.ofEntries(
            Map.entry("UserController#list", Set.of("users.directory.read")),
            Map.entry("UserCollectionController#list", Set.of("users.directory.read")),
            Map.entry("UserController#adminContacts", Set.of("users.directory.read")),
            Map.entry("UserController#create", Set.of("users.users.create")),
            Map.entry("UserController#deactivate", Set.of("users.users.write")),
            Map.entry("UserController#changeRole", Set.of("users.roles.write")),
            Map.entry("WhitelistController#add", Set.of("users.whitelist.write")),
            Map.entry("WhitelistController#remove", Set.of("users.whitelist.write")),
            Map.entry("WhitelistController#list", Set.of("users.whitelist.read")),
            Map.entry("WhitelistController#request", Set.of("users.whitelist-requests.write")),
            Map.entry("WhitelistController#listRequests", Set.of("users.whitelist-requests.read")),
            Map.entry("WhitelistController#resolve", Set.of("users.whitelist-requests.resolve")),
            Map.entry("RequestCollectionController#list", Set.of("users.whitelist-requests.read")),
            Map.entry("RequestCollectionController#summary", Set.of("users.whitelist-requests.read")),
            Map.entry("StaffInvitationAdminController#revoke", Set.of("users.staff-invitations.write")),
            Map.entry("StaffInvitationAdminController#resend", Set.of("users.staff-invitations.write")),
            Map.entry("InvitationAdminController#revoke", Set.of("users.invitations.write")),
            Map.entry("AccessHistoryController#userHistory", Set.of("users.access-history.read")),
            Map.entry("AuditController#list", Set.of("users.audit.read")),
            Map.entry("AdminStatsController#stats", Set.of("users.stats.read")),
            Map.entry("LegalAdminController#termsAudit", Set.of("users.legal-terms.read")),
            Map.entry("LegalAdminController#list", Set.of("users.legal-terms.read")),
            Map.entry("LegalAdminController#getSettings", Set.of("users.legal-terms.read")),
            Map.entry("LegalAdminController#create", Set.of("users.legal-terms.write")),
            Map.entry("LegalAdminController#edit", Set.of("users.legal-terms.write")),
            Map.entry("LegalAdminController#schedule", Set.of("users.legal-terms.write")),
            Map.entry("LegalAdminController#cancel", Set.of("users.legal-terms.write")),
            Map.entry("LegalAdminController#delete", Set.of("users.legal-terms.write")),
            Map.entry("LegalAdminController#updateSettings", Set.of("users.legal-terms.write")),
            Map.entry("PlatformStatsController#stats", Set.of("platform.user-stats.read"))));

    /** Controller#method to the person roles allowed before permission enforcement. */
    static final Map<String, Set<String>> ROLES_OF = new TreeMap<>(Map.ofEntries(
            Map.entry("UserController#list", Set.of("ADMIN", "GESTOR", "PROFESSOR")),
            Map.entry("UserCollectionController#list", Set.of("ADMIN", "GESTOR", "PROFESSOR")),
            Map.entry("UserController#adminContacts", Set.of("ADMIN", "GESTOR", "PROFESSOR")),
            Map.entry("UserController#create", Set.of("ADMIN")),
            Map.entry("UserController#deactivate", Set.of("ADMIN", "GESTOR")),
            Map.entry("UserController#changeRole", Set.of("ADMIN", "GESTOR")),
            Map.entry("WhitelistController#add", Set.of("ADMIN", "GESTOR")),
            Map.entry("WhitelistController#remove", Set.of("ADMIN", "GESTOR")),
            Map.entry("WhitelistController#list", Set.of("ADMIN", "GESTOR")),
            Map.entry("WhitelistController#request", Set.of("PROFESSOR")),
            Map.entry("WhitelistController#listRequests", Set.of("ADMIN", "GESTOR")),
            Map.entry("WhitelistController#resolve", Set.of("ADMIN", "GESTOR")),
            Map.entry("RequestCollectionController#list", Set.of("ADMIN", "GESTOR")),
            Map.entry("RequestCollectionController#summary", Set.of("ADMIN", "GESTOR")),
            Map.entry("StaffInvitationAdminController#revoke", Set.of("ADMIN", "GESTOR")),
            Map.entry("StaffInvitationAdminController#resend", Set.of("ADMIN", "GESTOR")),
            Map.entry("InvitationAdminController#revoke", Set.of("ADMIN")),
            Map.entry("AccessHistoryController#userHistory", Set.of("ADMIN")),
            Map.entry("AuditController#list", Set.of("ADMIN")),
            Map.entry("AdminStatsController#stats", Set.of("ADMIN", "GESTOR")),
            Map.entry("LegalAdminController#termsAudit", Set.of("ADMIN")),
            Map.entry("LegalAdminController#list", Set.of("ADMIN")),
            Map.entry("LegalAdminController#getSettings", Set.of("ADMIN")),
            Map.entry("LegalAdminController#create", Set.of("ADMIN")),
            Map.entry("LegalAdminController#edit", Set.of("ADMIN")),
            Map.entry("LegalAdminController#schedule", Set.of("ADMIN")),
            Map.entry("LegalAdminController#cancel", Set.of("ADMIN")),
            Map.entry("LegalAdminController#delete", Set.of("ADMIN")),
            Map.entry("LegalAdminController#updateSettings", Set.of("ADMIN"))));

    /** Platform-only permissions use the platform pack for their default grant. */
    private static final Map<String, Set<String>> PLATFORM_ROLE_EXCEPTIONS = Map.of(
            "PlatformStatsController#stats", Set.of("ADMIN"));

    /**
     * Legal terms endpoints are platform-only: no person role holds their permissions any more, so the
     * role-to-pack equivalence below does not apply to them (see {@link #legalTermsAreHeldByNoPersonRole()}).
     */
    private static final Set<String> PLATFORM_ONLY_PERMISSIONS =
            Set.of("users.legal-terms.read", "users.legal-terms.write");

    // An endpoint with no mapped permission is not platform-only: containsAll is true for an empty set,
    // which would skip it silently instead of comparing it.
    /**
     * Tells whether a guarded endpoint is closed to every organization role: its permission is held only by
     * platform accounts.
     *
     * @param endpoint the {@code Controller#method} key
     * @return {@code true} for the legal terms routes and the platform statistics
     */
    static boolean isPlatformOnly(String endpoint) {
        return isPlatformOnly(PERMISSION_OF.get(endpoint)) || PLATFORM_ROLE_EXCEPTIONS.containsKey(endpoint);
    }

    private static boolean isPlatformOnly(Set<String> permissions) {
        return permissions != null && !permissions.isEmpty() && PLATFORM_ONLY_PERMISSIONS.containsAll(permissions);
    }

    private static final Map<String, Set<String>> GUARDED_PERMISSIONS = new TreeMap<>();
    private static final Map<String, Set<String>> GUARDED_LEGACY_ROLES = new TreeMap<>();
    private static final Map<String, Set<String>> GUARDED_PLATFORM_ROLES = new TreeMap<>();
    private static final Set<String> REMAINING_PREAUTHORIZE_ROLES = new TreeSet<>();

    @BeforeAll
    static void discoverGuardedEndpoints() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (var definition : scanner.findCandidateComponents(ROOT)) {
            Class<?> controller = Class.forName(((AnnotatedBeanDefinition) definition).getBeanClassName());
            for (Method method : controller.getDeclaredMethods()) {
                String endpoint = controller.getSimpleName() + "#" + method.getName();
                PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
                if (preAuthorize != null) {
                    REMAINING_PREAUTHORIZE_ROLES.addAll(personRolesIn(preAuthorize.value()));
                }

                if (!PERMISSION_OF.containsKey(endpoint)) {
                    continue;
                }
                RequirePermission permission = method.getAnnotation(RequirePermission.class);
                if (permission == null) {
                    permission = controller.getAnnotation(RequirePermission.class);
                }
                if (permission == null) {
                    continue;
                }
                GUARDED_PERMISSIONS.put(endpoint, Set.of(permission.value()));
                Set<String> roles = Set.of(permission.legacyRoles());
                if (PLATFORM_ROLE_EXCEPTIONS.containsKey(endpoint)) {
                    GUARDED_PLATFORM_ROLES.put(endpoint, roles);
                } else if (!roles.isEmpty()) {
                    GUARDED_LEGACY_ROLES.put(endpoint, roles);
                }
            }
        }
    }

    private static Set<String> personRolesIn(String expression) {
        Set<String> roles = new TreeSet<>();
        var matcher = java.util.regex.Pattern.compile("has(?:Any)?Role\\(([^)]*)\\)").matcher(expression);
        while (matcher.find()) {
            var names = java.util.regex.Pattern.compile("'([A-Z_]+)'").matcher(matcher.group(1));
            while (names.find()) {
                if (PERSON_ROLES.contains(names.group(1))) {
                    roles.add(names.group(1));
                }
            }
        }
        return roles;
    }

    @Test
    void everyMappedEndpointUsesItsPermissionAndDevelopRoleSet() {
        assertThat(GUARDED_PERMISSIONS.keySet()).containsExactlyInAnyOrderElementsOf(PERMISSION_OF.keySet());
        assertThat(GUARDED_PERMISSIONS).isEqualTo(PERMISSION_OF);
        assertThat(GUARDED_LEGACY_ROLES).isEqualTo(ROLES_OF);
        assertThat(GUARDED_PLATFORM_ROLES).isEqualTo(PLATFORM_ROLE_EXCEPTIONS);
        assertThat(REMAINING_PREAUTHORIZE_ROLES).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "PROFESSOR", "GESTOR", "ADMIN"})
    void factoryPackGivesAccessToTheSameEndpointsTheRoleHadBefore(String role) {
        Set<String> byRole = new TreeSet<>();
        ROLES_OF.forEach((endpoint, roles) -> {
            if (roles.contains(role) && !isPlatformOnly(PERMISSION_OF.get(endpoint))) {
                byRole.add(endpoint);
            }
        });
        Set<String> held = FactoryPack.forRole(role).permissions();
        Set<String> byPermission = new TreeSet<>();
        PERMISSION_OF.forEach((endpoint, permission) -> {
            if (!isPlatformOnly(permission) && permission.stream().anyMatch(held::contains)) {
                byPermission.add(endpoint);
            }
        });

        assertThat(byPermission).isEqualTo(byRole);
    }

    @Test
    void eachPermissionIsHeldByExactlyItsPreviousFactoryRoles() {
        PERMISSION_OF.forEach((endpoint, permission) -> {
            if (isPlatformOnly(permission)) {
                return;
            }
            Set<String> rolesHoldingPermission = PERSON_ROLES.stream()
                    .filter(role -> permission.stream().anyMatch(FactoryPack.forRole(role).permissions()::contains))
                    .collect(java.util.stream.Collectors.toSet());
            assertThat(rolesHoldingPermission).as(endpoint).isEqualTo(ROLES_OF.getOrDefault(endpoint, Set.of()));
        });
    }

    @Test
    void legalTermsAreHeldByNoPersonRole() {
        for (String role : PERSON_ROLES) {
            assertThat(FactoryPack.forRole(role).permissions()).as(role)
                    .doesNotContainAnyElementsOf(PLATFORM_ONLY_PERMISSIONS);
        }
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).containsAll(PLATFORM_ONLY_PERMISSIONS);
    }

    @Test
    void llmOwnDataReadsAreStudentOnlyAndStaffReadsStayWithStaff() {
        Set<String> ownDataCodes = Set.of("llm.my-budget.read", "llm.my-evaluation.read");
        Set<String> staffCodes = Set.of("llm.budget.read", "llm.evaluation.read", "llm.rag.read");

        assertThat(FactoryPack.STUDENT.permissions()).containsAll(ownDataCodes).doesNotContainAnyElementsOf(staffCodes);
        assertThat(FactoryPack.STUDENT.permissions()).doesNotContain("llm.my-rag.read");
        List.of(FactoryPack.PROFESSOR, FactoryPack.GESTOR, FactoryPack.ADMIN).forEach(pack -> {
            assertThat(pack.permissions()).containsAll(staffCodes).doesNotContainAnyElementsOf(ownDataCodes);
        });
    }

    @Test
    void theFourRolePacksKeepOnlyUsersPermissionsNeededByEndpoints() {
        Set<String> needed = new HashSet<>();
        PERMISSION_OF.values().forEach(needed::addAll);
        needed.add("users.organization.read");
        // Guards the cohort student profile endpoint; Courses confirms the cohort relation on every call.
        needed.add("users.cohort-student-profile.read");
        needed.add("users.organization.write");
        // This permission controls the admin-wide directory projection after the route gate.
        needed.add("users.users.read");
        // These permissions guard the pack and account-access administration endpoints.
        needed.addAll(Set.of("users.access.read", "users.access.write", "users.pack.read", "users.pack.write"));
        // The privacy (ARCO) surface: data requests, retention, privacy audit and profile.
        needed.addAll(Set.of("users.data-requests.read", "users.data-requests.resolve",
                "users.data-requests.execute", "users.data-requests.create", "users.data-requests.intake",
                "users.retention.read", "users.retention.write", "users.retention-holds.write",
                "users.data-batch.execute", "users.privacy-audit.read", "users.privacy-profile.write",
                "users.sealed-identity.reveal"));
        List<FactoryPack> rolePacks = List.of(FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR,
                FactoryPack.ADMIN);

        rolePacks.forEach(pack -> assertThat(pack.permissions().stream()
                .filter(permission -> permission.startsWith("users.")))
                .allMatch(needed::contains));
    }
}
