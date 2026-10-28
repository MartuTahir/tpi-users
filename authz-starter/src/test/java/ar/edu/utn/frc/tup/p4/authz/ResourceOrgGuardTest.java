package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ResourceOrgGuardTest {
    final AuthzProperties properties = new AuthzProperties();
    final ResourceOrgGuard guard = new ResourceOrgGuard(properties, SupportGrantPermissionChecker.denyAll(), new DecisionLogger());
    final CallerContext person = CallerContext.person(identity(ORG));

    @ParameterizedTest @EnumSource(AuthzProperties.Mode.class)
    void organizationGuardIsEnforcedInEveryMode(AuthzProperties.Mode mode) {
        properties.setMode(mode);
        guard.require(person, ORG);
        assertThatThrownBy(() -> guard.require(person, OTHER_ORG)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void platformRequiresSupportSessionAndCurrentGrant() {
        var platform = CallerContext.platform(USER, ORG, true, null);
        var supported = new ResourceOrgGuard(properties, (actor, organization) -> actor.equals(USER)
                && organization.equals(ORG), new DecisionLogger());
        supported.require(platform, ORG);
        assertThatThrownBy(() -> supported.require(CallerContext.platform(USER, ORG, false, null), ORG))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> supported.require(CallerContext.platform(USER, ORG, true, null), OTHER_ORG))
                .isInstanceOf(ResourceNotFoundException.class);

        var revoked = new ResourceOrgGuard(properties, (actor, organization) -> false, new DecisionLogger());
        assertThatThrownBy(() -> revoked.require(platform, ORG)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void grantCheckerFailureAndAdminRoleDoNotBypassSupport() {
        var broken = new ResourceOrgGuard(properties, (actor, organization) -> { throw new IllegalStateException(); }, new DecisionLogger());
        var platform = CallerContext.platform(USER, ORG, true, identity(null, "ADMIN"));
        assertThatThrownBy(() -> broken.require(platform, ORG)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.require(CallerContext.platform(USER, ORG, false, identity(null, "ADMIN")), ORG))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void serviceCallsUseRowOrganizationAndDistinguishAutonomousFromDelegatedActor() {
        var autonomous = CallerContext.service("course-service", Set.of("course.cohort.read"), null, identity(null));
        var delegated = CallerContext.service("course-service", Set.of("course.cohort.write"), USER, identity(null));
        autonomous.requireScope("course.cohort.read");
        delegated.requireScope("course.cohort.write");
        guard.require(autonomous, ORG);
        guard.require(delegated, ORG);
        assertThat(autonomous.actsOnBehalfOfPerson()).isFalse();
        assertThat(autonomous.attributedUserId()).isNull();
        assertThat(delegated.actsOnBehalfOfPerson()).isTrue();
        assertThat(delegated.attributedUserId()).isEqualTo(USER);
        assertThatThrownBy(() -> delegated.requireScope("course.cohort.delete"))
                .isInstanceOf(PermissionDeniedException.class);
    }

    @Test void childOrganizationIsResolvedFromPersistedParent() {
        var child = new Child(UUID.randomUUID(), UUID.randomUUID());
        var parent = new Parent(child.parentId(), ORG);
        guard.requireViaParent(person, child, row -> row.parentId().equals(parent.id()) ? parent : null,
                parentRow -> parentRow.organizationId());
        assertThatThrownBy(() -> guard.requireViaParent(CallerContext.person(identity(OTHER_ORG)), child,
                row -> row.parentId().equals(parent.id()) ? parent : null, Parent::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireViaParent(person, child, row -> null, Parent::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void newRowsInheritPersistedParentOrganizationAndReferencesCannotCrossOrganizations() {
        var autonomous = CallerContext.service("course-service", Set.of("course.cohort.write"), null, identity(null));
        var parent = new Parent(UUID.randomUUID(), ORG);
        assertThat(guard.organizationFromParent(autonomous, parent, Parent::organizationId)).isEqualTo(ORG);
        guard.requireSameOrganization(autonomous, new Row(ORG), Row::organizationId, parent, Parent::organizationId);
        assertThatThrownBy(() -> guard.requireSameOrganization(autonomous, new Row(OTHER_ORG), Row::organizationId,
                parent, Parent::organizationId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void assessmentIsBoundToPersistedAttemptAndItsOrganization() {
        UUID attemptId = UUID.randomUUID();
        var attempt = new Attempt(attemptId, ORG);
        var assessment = CallerContext.assessment(attemptId, attempt.organizationId(), Set.of("assessment.attempt.read"), null);
        assessment.requireScope("assessment.attempt.read");
        guard.requireAssessmentAttempt(assessment, attempt, Attempt::id, Attempt::organizationId);
        assertThat(guard.queryAssessmentOrganization(assessment, attempt, Attempt::id, Attempt::organizationId))
                .isEqualTo(ORG);
        var resource = new AssessmentResource(attemptId, ORG);
        guard.requireAssessmentResource(assessment, resource, AssessmentResource::attemptId,
                AssessmentResource::organizationId);
        assertThatThrownBy(() -> guard.require(assessment, ORG)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.queryOrganization(assessment, ORG)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireAssessmentResource(assessment,
                new AssessmentResource(OTHER_USER, ORG), AssessmentResource::attemptId,
                AssessmentResource::organizationId)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireAssessmentResource(assessment,
                new AssessmentResource(attemptId, OTHER_ORG), AssessmentResource::attemptId,
                AssessmentResource::organizationId)).isInstanceOf(ResourceNotFoundException.class);
        var queued = guard.captureAssessmentAsyncContext(assessment, attempt, Attempt::id,
                Attempt::organizationId, Set.of(USER), "assessment-job");
        assertThat(queued.organizationId()).isEqualTo(ORG);
        assertThat(queued.actorUserId()).isNull();
        assertThatThrownBy(() -> guard.requireAssessmentAttempt(
                CallerContext.assessment(OTHER_USER, ORG, Set.of(), null), attempt, Attempt::id, Attempt::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireAssessmentAttempt(
                CallerContext.assessment(attemptId, OTHER_ORG, Set.of(), null), attempt, Attempt::id, Attempt::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void queryScopeIsCheckedBeforeRepositoryPaginationAndCount() {
        assertThat(guard.queryOrganization(person, ORG)).isEqualTo(ORG);
        assertThatThrownBy(() -> guard.queryOrganization(person, OTHER_ORG)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void queuedWorkPersistsOrganizationActorResourceIdsAndIdempotencyKey() {
        var resource = new Row(ORG);
        var context = guard.captureAsyncContext(person, resource, Row::organizationId, Set.of(USER), "job-55");
        assertThat(context.organizationId()).isEqualTo(ORG);
        assertThat(context.actorUserId()).isEqualTo(USER);
        assertThat(context.resourceIds()).containsExactly(USER);
        assertThat(context.idempotencyKey()).isEqualTo("job-55");

        var worker = CallerContext.service("course-worker", Set.of("course.cohort.write"), null, null);
        guard.requireAsyncContext(worker, context, USER, resource, Row::organizationId);
        guard.requireAsyncContext(worker, context, USER, resource, Row::organizationId);
        assertThatThrownBy(() -> guard.requireAsyncContext(worker, context, OTHER_USER,
                new Row(OTHER_ORG), Row::organizationId)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireAsyncContext(person, context, USER, resource, Row::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test void resolverFailuresAndMissingResourceOrganizationReturnTheSameException() {
        assertThatThrownBy(() -> guard.require((AuthzIdentity) null, ORG))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.require(person, new Row(null), Row::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.require(person, new Row(ORG), row -> { throw new IllegalStateException(); }))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.require(person, (Row) null, Row::organizationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private record Row(UUID organizationId) { }
    private record Parent(UUID id, UUID organizationId) { }
    private record Child(UUID id, UUID parentId) { }
    private record Attempt(UUID id, UUID organizationId) { }
    private record AssessmentResource(UUID attemptId, UUID organizationId) { }
}
