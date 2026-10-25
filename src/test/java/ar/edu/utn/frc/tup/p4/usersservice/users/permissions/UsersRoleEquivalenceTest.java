package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task P3b for Users: each endpoint's permission reproduces the access each
 * role had before permission enforcement. The tables below are the contract.
 */
class UsersRoleEquivalenceTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4.usersservice";

    private static final Set<String> PERSON_ROLES = Set.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN");

    private static final Pattern PERMISSION = Pattern.compile(
            "@usersAuthorization\\.allowed(?:Any)?\\(authentication, ((?:'[^']+'(?:, )?)+)\\)");

    private static final Pattern ROLE_GUARD = Pattern.compile("has(?:Any)?Role\\(([^)]*)\\)");

    private static final Pattern ROLE_OR_CODE = Pattern.compile("'([^']+)'");

    private static final Pattern ROLE = Pattern.compile("'([A-Z_]+)'");

    /** Controller#method to its replacement permission. */
    static final Map<String, Set<String>> PERMISSION_OF = new TreeMap<>(Map.ofEntries(
            Map.entry("UserController#list", Set.of(UsersPermissions.USERS_READ, UsersPermissions.DIRECTORY_READ)),
            Map.entry("UserCollectionController#list",
                    Set.of(UsersPermissions.USERS_READ, UsersPermissions.DIRECTORY_READ)),
            Map.entry("UserController#adminContacts", Set.of(UsersPermissions.DIRECTORY_READ)),
            Map.entry("UserController#create", Set.of(UsersPermissions.USERS_CREATE)),
            Map.entry("UserController#deactivate", Set.of(UsersPermissions.USERS_WRITE)),
            Map.entry("UserController#changeRole", Set.of(UsersPermissions.ROLES_WRITE)),
            Map.entry("WhitelistController#add", Set.of(UsersPermissions.WHITELIST_WRITE)),
            Map.entry("WhitelistController#remove", Set.of(UsersPermissions.WHITELIST_WRITE)),
            Map.entry("WhitelistController#list", Set.of(UsersPermissions.WHITELIST_READ)),
            Map.entry("WhitelistController#request", Set.of(UsersPermissions.WHITELIST_REQUESTS_WRITE)),
            Map.entry("WhitelistController#listRequests", Set.of(UsersPermissions.WHITELIST_REQUESTS_READ)),
            Map.entry("WhitelistController#resolve", Set.of(UsersPermissions.WHITELIST_REQUESTS_RESOLVE)),
            Map.entry("StaffInvitationAdminController#revoke", Set.of(UsersPermissions.STAFF_INVITATIONS_WRITE)),
            Map.entry("StaffInvitationAdminController#resend", Set.of(UsersPermissions.STAFF_INVITATIONS_WRITE)),
            Map.entry("InvitationAdminController#revoke", Set.of(UsersPermissions.INVITATIONS_WRITE)),
            Map.entry("AccessHistoryController#userHistory", Set.of(UsersPermissions.ACCESS_HISTORY_READ)),
            Map.entry("AuditController#list", Set.of(UsersPermissions.AUDIT_READ)),
            Map.entry("AdminStatsController#stats", Set.of(UsersPermissions.STATS_READ)),
            Map.entry("PlatformStatsController#stats", Set.of(UsersPermissions.PLATFORM_USER_STATS_READ))));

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
            Map.entry("StaffInvitationAdminController#revoke", Set.of("ADMIN", "GESTOR")),
            Map.entry("StaffInvitationAdminController#resend", Set.of("ADMIN", "GESTOR")),
            Map.entry("InvitationAdminController#revoke", Set.of("ADMIN")),
            Map.entry("AccessHistoryController#userHistory", Set.of("ADMIN")),
            Map.entry("AuditController#list", Set.of("ADMIN")),
            Map.entry("AdminStatsController#stats", Set.of("ADMIN", "GESTOR")),
            // Held by the platform pack only, never by a person role.
            Map.entry("PlatformStatsController#stats", Set.of())));

    private static final Map<String, Set<String>> GUARDED_PERMISSIONS = new TreeMap<>();
    private static final Map<String, Set<String>> GUARDED_LEGACY_ROLES = new TreeMap<>();
    private static final Map<String, Set<String>> PLATFORM_ROLE_EXCEPTIONS = Map.of(
            "PlatformSettingsController#gitLink", Set.of("ADMIN"),
            "PlatformSettingsController#changeGitLink", Set.of("ADMIN"),
            "AuditController#list", Set.of("ADMIN"));
    private static final Map<String, Set<String>> GUARDED_PLATFORM_ROLES = new TreeMap<>();

    @BeforeAll
    static void discoverGuardedEndpoints() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (var definition : scanner.findCandidateComponents(ROOT)) {
            Class<?> controller = Class.forName(((AnnotatedBeanDefinition) definition).getBeanClassName());
            for (Method method : controller.getDeclaredMethods()) {
                PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
                if (guard == null) {
                    continue;
                }
                String endpoint = controller.getSimpleName() + "#" + method.getName();
                Matcher permission = PERMISSION.matcher(guard.value());
                if (permission.find()) {
                    Set<String> codes = new TreeSet<>();
                    Matcher quoted = ROLE_OR_CODE.matcher(permission.group(1));
                    while (quoted.find()) {
                        codes.add(quoted.group(1));
                    }
                    GUARDED_PERMISSIONS.put(endpoint, codes);
                }
                Set<String> roles = rolesIn(guard.value());
                if (!roles.isEmpty()) {
                    if (PLATFORM_ROLE_EXCEPTIONS.containsKey(endpoint)) {
                        GUARDED_PLATFORM_ROLES.put(endpoint, roles);
                    } else {
                        GUARDED_LEGACY_ROLES.put(endpoint, roles);
                    }
                }
            }
        }
    }

    private static Set<String> rolesIn(String expression) {
        Set<String> roles = new TreeSet<>();
        Matcher calls = ROLE_GUARD.matcher(expression);
        while (calls.find()) {
            Matcher names = ROLE.matcher(calls.group(1));
            while (names.find()) {
                if (PERSON_ROLES.contains(names.group(1))) {
                    roles.add(names.group(1));
                }
            }
        }
        return roles;
    }

    @Test
    void everyMappedEndpointUsesItsPermissionAndNoPersonRoleGuardRemains() {
        assertThat(GUARDED_PERMISSIONS.keySet()).containsExactlyInAnyOrderElementsOf(PERMISSION_OF.keySet());
        assertThat(GUARDED_PERMISSIONS).isEqualTo(PERMISSION_OF);
        assertThat(GUARDED_LEGACY_ROLES).isEmpty();
    }

    @Test
    void platformSettingsRemainRestrictedToPlatformAdministrators() {
        assertThat(GUARDED_PLATFORM_ROLES).isEqualTo(PLATFORM_ROLE_EXCEPTIONS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "PROFESSOR", "GESTOR", "ADMIN"})
    void factoryPackGivesAccessToTheSameEndpointsTheRoleHadBefore(String role) {
        Set<String> byRole = new TreeSet<>();
        ROLES_OF.forEach((endpoint, roles) -> {
            if (roles.contains(role)) {
                byRole.add(endpoint);
            }
        });
        Set<String> held = FactoryPack.forRole(role).permissions();
        Set<String> byPermission = new TreeSet<>();
        PERMISSION_OF.forEach((endpoint, permission) -> {
            if (permission.stream().anyMatch(held::contains)) {
                byPermission.add(endpoint);
            }
        });

        assertThat(byPermission).isEqualTo(byRole);
    }

    @Test
    void eachPermissionIsHeldByExactlyItsPreviousFactoryRoles() {
        PERMISSION_OF.forEach((endpoint, permission) -> {
            Set<String> rolesHoldingPermission = PERSON_ROLES.stream()
                    .filter(role -> permission.stream().anyMatch(FactoryPack.forRole(role).permissions()::contains))
                    .collect(java.util.stream.Collectors.toSet());
            assertThat(rolesHoldingPermission).as(endpoint).isEqualTo(ROLES_OF.get(endpoint));
        });
    }

    @Test
    void theFourRolePacksKeepOnlyUsersPermissionsNeededByEndpoints() {
        Set<String> needed = new HashSet<>();
        PERMISSION_OF.values().forEach(needed::addAll);
        // Organization-domain handlers enforce these permissions in the service layer.
        needed.add(UsersPermissions.ORGANIZATION_READ);
        needed.add(UsersPermissions.ORGANIZATION_WRITE);
        List<FactoryPack> rolePacks = List.of(FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR,
                FactoryPack.ADMIN);

        rolePacks.forEach(pack -> assertThat(pack.permissions().stream()
                .filter(permission -> permission.startsWith("users.")))
                .allMatch(needed::contains));
    }
}
