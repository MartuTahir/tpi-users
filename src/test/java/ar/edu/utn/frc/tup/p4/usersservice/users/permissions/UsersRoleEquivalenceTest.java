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
 * Task P3b for Users: the endpoints a role may call today through
 * {@code @PreAuthorize} are exactly the endpoints whose permission the
 * matching factory pack holds. The endpoint to permission table below is the
 * contract; a role-guarded endpoint missing from it fails the suite.
 */
class UsersRoleEquivalenceTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4.usersservice";

    private static final Set<String> PERSON_ROLES = Set.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN");

    private static final Pattern ROLES = Pattern.compile("has(?:Any)?Role\\(([^)]*)\\)");

    private static final Pattern NAME = Pattern.compile("'(\\w+)'");

    /** Controller#method to the permission that replaces its role guard. */
    private static final Map<String, String> PERMISSION_OF = new TreeMap<>(Map.ofEntries(
            Map.entry("UserController#list", UsersPermissions.USERS_READ),
            Map.entry("UserController#create", UsersPermissions.USERS_CREATE),
            Map.entry("UserController#deactivate", UsersPermissions.USERS_WRITE),
            Map.entry("UserController#changeRole", UsersPermissions.ROLES_WRITE),
            Map.entry("WhitelistController#add", UsersPermissions.WHITELIST_WRITE),
            Map.entry("WhitelistController#remove", UsersPermissions.WHITELIST_WRITE),
            Map.entry("WhitelistController#list", UsersPermissions.WHITELIST_READ),
            Map.entry("WhitelistController#request", UsersPermissions.WHITELIST_REQUESTS_WRITE),
            Map.entry("WhitelistController#listRequests", UsersPermissions.WHITELIST_REQUESTS_READ),
            Map.entry("WhitelistController#resolve", UsersPermissions.WHITELIST_REQUESTS_RESOLVE),
            Map.entry("StaffInvitationAdminController#revoke", UsersPermissions.STAFF_INVITATIONS_WRITE),
            Map.entry("StaffInvitationAdminController#resend", UsersPermissions.STAFF_INVITATIONS_WRITE),
            Map.entry("InvitationAdminController#revoke", UsersPermissions.INVITATIONS_WRITE),
            Map.entry("AccessHistoryController#userHistory", UsersPermissions.ACCESS_HISTORY_READ),
            Map.entry("AuditController#list", UsersPermissions.AUDIT_READ)));

    /** Controller#method to the person roles its guard lets through. */
    private static final Map<String, Set<String>> ROLES_OF = new TreeMap<>();

    @BeforeAll
    static void discoverRoleGuardedEndpoints() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (var definition : scanner.findCandidateComponents(ROOT)) {
            Class<?> controller = Class.forName(((AnnotatedBeanDefinition) definition).getBeanClassName());
            for (Method method : controller.getDeclaredMethods()) {
                PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
                Set<String> roles = guard == null ? Set.of() : personRolesIn(guard.value());
                if (!roles.isEmpty()) {
                    ROLES_OF.put(controller.getSimpleName() + "#" + method.getName(), roles);
                }
            }
        }
    }

    private static Set<String> personRolesIn(String expression) {
        Set<String> roles = new TreeSet<>();
        Matcher call = ROLES.matcher(expression);
        while (call.find()) {
            Matcher name = NAME.matcher(call.group(1));
            while (name.find()) {
                if (PERSON_ROLES.contains(name.group(1))) {
                    roles.add(name.group(1));
                }
            }
        }
        return roles;
    }

    @Test
    void everyRoleGuardedEndpointHasAPermissionAndNoMappingIsStale() {
        assertThat(ROLES_OF.keySet()).containsExactlyInAnyOrderElementsOf(PERMISSION_OF.keySet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "PROFESSOR", "GESTOR", "ADMIN"})
    void theRolePackGivesAccessToTheSameEndpointsTheRoleHadBefore(String role) {
        Set<String> byRole = new TreeSet<>();
        ROLES_OF.forEach((endpoint, roles) -> {
            if (roles.contains(role)) {
                byRole.add(endpoint);
            }
        });
        Set<String> held = FactoryPack.forRole(role).permissions();
        Set<String> byPermission = new TreeSet<>();
        PERMISSION_OF.forEach((endpoint, permission) -> {
            if (held.contains(permission)) {
                byPermission.add(endpoint);
            }
        });

        assertThat(byPermission).isEqualTo(byRole);
    }

    @Test
    void theFourRolePacksHoldNothingNoEndpointNeeds() {
        Set<String> needed = new HashSet<>(PERMISSION_OF.values());
        List<FactoryPack> rolePacks = List.of(FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR,
                FactoryPack.ADMIN);

        rolePacks.forEach(pack -> assertThat(needed).containsAll(pack.permissions()));
    }
}
