package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PermissionEvaluatorTest {
    final AuthzProperties properties = new AuthzProperties();
    final MutableClock clock = new MutableClock();
    final AtomicInteger calls = new AtomicInteger();
    final AtomicBoolean down = new AtomicBoolean();
    PermissionSnapshot response = snapshot(USER);
    final PermissionCache cache = new PermissionCache(user -> {
        calls.incrementAndGet();
        if (down.get()) { throw new UsersUnavailableException(); }
        return response;
    }, clock, properties.getCache());
    final PermissionEvaluator evaluator = new PermissionEvaluator(properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());

    @Test void offAppliesRolesWithoutCallingUsers() {
        evaluator.require(identity(ORG, "PROFESSOR"), PERMISSION, new String[]{"PROFESSOR"});
        assertThatThrownBy(() -> evaluator.require(identity(ORG, "STUDENT"), PERMISSION, new String[]{"PROFESSOR"}))
                .isInstanceOf(PermissionDeniedException.class);
        assertThat(calls).hasValue(0);
    }
    @Test void shadowPreservesRoleDecisionInBothDirectionsAndDuringOutage() {
        properties.setMode(AuthzProperties.Mode.SHADOW);
        assertThatThrownBy(() -> evaluator.require(identity(ORG, "STUDENT"), PERMISSION, new String[]{"PROFESSOR"}))
                .isInstanceOf(PermissionDeniedException.class);
        response = new PermissionSnapshot(USER, ORG, 18, Set.of());
        cache.invalidateAll();
        evaluator.require(identity(ORG, "PROFESSOR"), PERMISSION, new String[]{"PROFESSOR"});
        down.set(true);
        cache.invalidateAll();
        evaluator.require(identity(ORG, "PROFESSOR"), PERMISSION, new String[]{"PROFESSOR"});
    }
    @Test void onUsesPermissionsRegardlessOfLegacyRoleAndDeniesMissingPermission() {
        properties.setMode(AuthzProperties.Mode.ON);
        evaluator.require(identity(ORG, "STUDENT"), PERMISSION, new String[]{"PROFESSOR"});
        assertThatThrownBy(() -> evaluator.require(identity(ORG, "ADMIN"), "course.cohort.write", new String[]{"ADMIN"}))
                .isInstanceOf(PermissionDeniedException.class);
    }
    @Test void onDeniesUnavailableFirstReadAndAfterGrace() {
        properties.setMode(AuthzProperties.Mode.ON);
        down.set(true);
        assertThatThrownBy(() -> evaluator.require(identity(ORG), PERMISSION, new String[]{})).isInstanceOf(PermissionDeniedException.class);
        down.set(false);
        evaluator.require(identity(ORG), PERMISSION, new String[]{});
        down.set(true);
        clock.advance(Duration.ofSeconds(359));
        evaluator.require(identity(ORG), PERMISSION, new String[]{});
        clock.advance(Duration.ofSeconds(1));
        assertThatThrownBy(() -> evaluator.require(identity(ORG), PERMISSION, new String[]{})).isInstanceOf(PermissionDeniedException.class);
    }
    @Test void snapshotMustBelongToHeaderOrganization() {
        properties.setMode(AuthzProperties.Mode.ON);
        assertThatThrownBy(() -> evaluator.require(identity(OTHER_ORG), PERMISSION, new String[]{})).isInstanceOf(PermissionDeniedException.class);
    }
    @Test void noRequestContextDeniesInAllModes() {
        for (var mode : AuthzProperties.Mode.values()) {
            properties.setMode(mode);
            assertThatThrownBy(() -> evaluator.require(AuthzIdentity.current(properties.getHeaders()), PERMISSION, new String[]{}))
                    .isInstanceOf(PermissionDeniedException.class);
        }
    }
    @Test void serviceAndAssessmentStayOutsidePersonMechanism() {
        properties.setMode(AuthzProperties.Mode.ON);
        for (var type : new String[]{"service", "assessment"}) {
            var request = request();
            request.removeHeader("X-Principal-Type");
            request.addHeader("X-Principal-Type", type);
            evaluator.require(AuthzIdentity.from(request, properties.getHeaders()), PERMISSION, new String[]{"ADMIN"});
        }
        assertThat(calls).hasValue(0);
    }

    @Test void delegatedActorPermissionIsEvaluatedAgainstTheResourceOrganization() {
        var delegated = CallerContext.service("course-service", Set.of("course.cohort.write"), USER, identity(null));
        delegated.requireScope("course.cohort.write");
        evaluator.requireDelegatedActor(delegated, ORG, PERMISSION, false);

        assertThatThrownBy(() -> evaluator.requireDelegatedActor(delegated, OTHER_ORG, PERMISSION, false))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> evaluator.requireDelegatedActor(
                CallerContext.service("course-service", Set.of(), null, identity(null)), ORG, PERMISSION, false))
                .isInstanceOf(PermissionDeniedException.class);
        assertThatThrownBy(() -> evaluator.requireDelegatedActor(
                CallerContext.service("", Set.of("course.cohort.read"), USER, identity(null)), ORG, PERMISSION, false))
                .isInstanceOf(PermissionDeniedException.class);
        assertThatThrownBy(() -> delegated.requireScope("course.cohort.delete"))
                .isInstanceOf(PermissionDeniedException.class);
    }
}
