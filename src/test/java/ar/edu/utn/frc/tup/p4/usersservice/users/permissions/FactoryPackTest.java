package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FactoryPackTest {

    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$");
    private static final Set<String> PLATFORM_SCOPED_SERVICE_PERMISSIONS = Set.of(
            "backoffice.global-parameters.read", "notifications.categories.write",
            "notifications.templates.write", "notifications.triggers.write",
            "users.legal-terms.read", "users.legal-terms.write");

    @Test
    void thereAreSevenPacksAndTheRoleOnesAreTheFourRoles() {
        assertThat(FactoryPack.values()).extracting(Enum::name).containsExactly(
                "STUDENT", "PROFESSOR", "GESTOR", "ADMIN", "ORG_ADMIN", "PLATFORM_SUPER_ADMIN",
                "PLATFORM_VIEWER");
    }

    @Test
    void factoryPacksHaveBilingualNamesAndDescriptions() {
        assertThat(FactoryPack.values()).allSatisfy(pack -> {
            assertThat(pack.nameEs()).isNotBlank();
            assertThat(pack.nameEn()).isNotBlank();
            assertThat(pack.descriptionEs()).isNotBlank();
            assertThat(pack.descriptionEn()).isNotBlank();
        });
    }

    @ParameterizedTest
    @EnumSource(FactoryPack.class)
    void everyPermissionIsAWellFormedCode(FactoryPack pack) {
        assertThat(pack.permissions()).allMatch(code -> CODE.matcher(code).matches());
    }

    @ParameterizedTest
    @EnumSource(FactoryPack.class)
    void aPackOnlyHoldsTheScopeOfItsKind(FactoryPack pack) {
        boolean platform = pack.kind() == AccountKind.PLATFORM;

        assertThat(pack.permissions()).allMatch(code ->
                (code.startsWith("platform.") || PLATFORM_SCOPED_SERVICE_PERMISSIONS.contains(code)) == platform);
    }

    @Test
    void rolePacksHaveTheRuntimeMatrixSizes() {
        assertThat(FactoryPack.STUDENT.permissions()).hasSize(82).contains(
                "engine-challenge.attempt.read", "engine-challenge.attempt.write", "engine-challenge.grade.read",
                "engine-challenge.my-attempt.read", "engine-challenge.node-attempt.read",
                "engine-challenge.progress.read", "market.assigned-market.read",
                "theoretical-challenge.attempt.read", "practical-challenge.attempt.read",
                "practical-challenge.workspace.write", "llm.my-budget.read", "llm.my-evaluation.read",
                "notifications.participant-directory.read", "practical-challenge.attempt-evaluation.write",
                "practical-challenge.my-workspace.read")
                .doesNotContain("llm.my-rag.read");
        assertThat(FactoryPack.PROFESSOR.permissions()).hasSize(187).contains(
                "users.directory.read", "users.whitelist-requests.write",
                "backoffice.alerts.read", "backoffice.csat.read", "backoffice.parameter.read",
                "backoffice.reports.read", "engine-challenge.marketplace.read",
                "notifications.moderation.read", "practical-challenge.review-mark.write",
                "notifications.broadcast.write", "practical-challenge.assessment-evidence.read",
                "course.course-base.write", "notifications.chat.clear", "notifications.chat-directory.read",
                "community.audit.read", "market.auction.write", "theoretical-challenge.item.write",
                "course.attendances.read", "course.attendance.write",
                "sandbox.target-assignment.read", "sandbox.target-assignment.write",
                "llm.course-agent.read", "llm.course-agent.write", "llm.personal-key.read",
                "llm.personal-key.write", "notifications.challenge-publish.write",
                "notifications.chat-broadcast.write", "notifications.participant-directory.read",
                "practical-challenge.attempt-evaluation.write", "practical-challenge.challenge-authoring.read",
                "practical-challenge.sokoban-authoring.read", "practical-challenge.workspace-status.read",
                "roadmap.badges.read");
        assertThat(FactoryPack.PROFESSOR.permissions()).doesNotContain(
                "users.users.read", "practical-challenge.sokoban.read");
        assertThat(FactoryPack.STUDENT.permissions()).doesNotContain("users.directory.read", "users.users.read");
        assertThat(FactoryPack.GESTOR.permissions()).hasSize(135).contains(
                "users.directory.read", "community.audit.read", "market.offer-status.write", "market.template.read",
                "community.cohort-oversight.read",
                "llm.course-agent.read", "llm.course-agent.write", "llm.personal-key.read",
                "llm.personal-key.write");
        assertThat(FactoryPack.ADMIN.permissions()).hasSize(246).contains(
                "users.directory.read", "users.users.read", "community.audit.read", "notifications.mail-log.read", "market.offer-status.write",
                "theoretical-challenge.correction.audit", "theoretical-challenge.integrity.audit",
                "theoretical-challenge.item.audit", "community.cohort-oversight.read",
                "sandbox.grading-profile.write", "sandbox.pipeline-target.read", "sandbox.pipeline-target.write",
                "llm.course-admin.write", "notifications.chat-broadcast.write");
        assertThat(FactoryPack.ORG_ADMIN.permissions()).hasSize(246);
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).hasSize(18);
    }

    @Test
    void gestorGetsTheHandoffPermissionsIncludingMarketplaceRead() {
        assertThat(FactoryPack.GESTOR.permissions()).hasSize(135).contains(
                "users.users.read", "users.users.write", "users.roles.write",
                "backoffice.reports.read", "backoffice.reports.write",
                "engine-challenge.marketplace.read", "notifications.moderation.read",
                "community.moderator.write", "roadmap.challenge-pool.read",
                "course.attendances.read", "course.attendance.write", "community.cohort-oversight.read")
                .doesNotContain("backoffice.alerts.read", "backoffice.org-reports.read");
    }

    @Test
    void theAdminPackHoldsOrganizationSettingsButNotTheProfessorOnlyRequest() {
        assertThat(FactoryPack.ADMIN.permissions()).hasSize(246)
                .contains("users.organization.read", "users.organization.write")
                .contains("backoffice.alerts.write", "backoffice.ingestion.read", "backoffice.parameter.read",
                        "engine-challenge.outbox.purge", "notifications.moderation-history.read",
                        "notifications.retention.write", "practical-challenge.review-mark.write",
                        "users.pack.write", "users.access.write", "accounting.coins.reverse",
                        "sandbox.target-assignment.read", "sandbox.target-assignment.write")
                .doesNotContain("users.whitelist-requests.write", "notifications.incident.write",
                        "notifications.appeals.resolve");
    }

    @Test
    void coursePermissionsMatchThePackageMatrixForEveryPack() {
        assertThat(coursePermissions(FactoryPack.STUDENT)).containsExactlyInAnyOrder(
                "course.attendance.self", "course.cohort-parameters.read", "course.cohort.configure",
                "course.cohort.read", "course.cohort.write", "course.content-repository.write",
                "course.content.read", "course.enrollment.self", "course.enrollments.read",
                "course.progress.self", "course.section-settings.write", "course.surveys.respond");
        assertThat(coursePermissions(FactoryPack.PROFESSOR)).containsExactlyInAnyOrder(
                "course.attendance.write", "course.attendances.read", "course.cohort-creation.write",
                "course.cohort-git.read", "course.cohort-parameters.read", "course.cohort-summary.read",
                "course.cohort.configure", "course.cohort.read", "course.cohort.write",
                "course.content-repository.write", "course.content.read", "course.content.write",
                "course.course-base.read", "course.course-base.write",
                "course.effective-restrictions.read", "course.enrollment.write",
                "course.enrollments.read", "course.git-installation.write", "course.groups.write",
                "course.institution.read", "course.invitations.read", "course.invitations.write",
                "course.section-settings.write", "course.surveys.read");
        assertThat(coursePermissions(FactoryPack.GESTOR)).containsExactlyInAnyOrder(
                "course.attendance.write", "course.attendances.read", "course.cohort-creation.write",
                "course.cohort-git.read", "course.cohort-parameters.read",
                "course.cohort-professors.read", "course.cohort-summary.read", "course.cohort.configure",
                "course.cohort.read", "course.cohort.write", "course.content-repository.write",
                "course.content.read", "course.content.write", "course.course-base.read",
                "course.course-base.write", "course.effective-restrictions.read",
                "course.enrollment.write", "course.enrollments.read", "course.git-installation.write",
                "course.groups.write", "course.institution.read", "course.institution.write",
                "course.invitations.read", "course.invitations.write", "course.memberships.replay",
                "course.professor-invitation.write", "course.section-settings.write",
                "course.stats.read", "course.surveys.read", "course.surveys.write",
                "course.cohort-management.write", "course.cohort-lifecycle.write",
                "course.section-availabilities.replay");
        assertThat(coursePermissions(FactoryPack.ADMIN)).containsExactlyInAnyOrder(
                "course.attendances.read", "course.attendance.self", "course.attendance.write",
                "course.cohort-archive.write", "course.cohort-content.write", "course.cohort-management.write",
                "course.cohort-scope.read", "course.cohort-lifecycle.write", "course.cohort-creation.write",
                "course.cohort-git.read", "course.cohort-parameters.read", "course.cohort-professors.read",
                "course.cohort-summary.read", "course.cohort.configure", "course.cohort.read",
                "course.cohort.write", "course.content-audit.read", "course.content-repository.write",
                "course.content.read", "course.content.write", "course.course-base.read",
                "course.course-base.write", "course.effective-restrictions.read", "course.enrollment.self",
                "course.enrollment.write", "course.enrollments.read", "course.git-installation.write",
                "course.groups.write", "course.institution.read", "course.institution.write",
                "course.interactive-html.write", "course.invitations.read", "course.invitations.write",
                "course.memberships.replay", "course.professor-invitation.write", "course.progress.self",
                "course.section-availabilities.replay", "course.section-settings.write", "course.stats.read",
                "course.surveys.read", "course.surveys.resend", "course.surveys.respond", "course.surveys.write");
        assertThat(coursePermissions(FactoryPack.ORG_ADMIN)).isEqualTo(coursePermissions(FactoryPack.ADMIN));
        assertThat(coursePermissions(FactoryPack.PLATFORM_SUPER_ADMIN)).isEmpty();
        assertThat(FactoryPack.GESTOR.permissions())
                .doesNotContain("course.enrollment.read", "users.users.create", "users.invitations.write",
                        "users.access-history.read", "users.audit.read", "users.whitelist-requests.write");
    }

    @Test
    void organizationAdminsReadAndWriteAiMonitoring() {
        assertThat(FactoryPack.ADMIN.permissions()).contains(
                "llm.consumption.read", "llm.provider.read", "llm.catalog.read", "llm.policy.read",
                "llm.consumption.write", "llm.provider.write", "llm.catalog.write", "llm.policy.write");
        assertThat(FactoryPack.ORG_ADMIN.permissions()).contains(
                "llm.consumption.read", "llm.provider.read", "llm.catalog.read", "llm.policy.read",
                "llm.consumption.write", "llm.provider.write", "llm.catalog.write", "llm.policy.write");
        for (FactoryPack pack : new FactoryPack[] {
                FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR, FactoryPack.PLATFORM_SUPER_ADMIN}) {
            assertThat(pack.permissions()).doesNotContain(
                    "llm.consumption.read", "llm.provider.read", "llm.catalog.read", "llm.policy.read",
                    "llm.consumption.write", "llm.provider.write", "llm.catalog.write", "llm.policy.write");
        }
    }

    @Test
    void orgAdminDoesEverythingAdminDoesAndAdministersTheOrganization() {
        assertThat(FactoryPack.ORG_ADMIN.permissions()).isEqualTo(FactoryPack.ADMIN.permissions())
                .contains("users.organization.write", "users.pack.write", "users.access.write")
                .hasSize(246);
    }

    @Test
    void theGitIntegrationWriteBelongsToTheAdministratorsAndNoLongerToThePlatform() {
        assertThat(FactoryPack.ADMIN.permissions()).contains("backoffice.git.write");
        assertThat(FactoryPack.ORG_ADMIN.permissions()).contains("backoffice.git.write");
        for (FactoryPack pack : new FactoryPack[] {
                FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR, FactoryPack.PLATFORM_SUPER_ADMIN}) {
            assertThat(pack.permissions()).as(pack.name()).doesNotContain("backoffice.git.write");
        }
    }

    @Test
    void theSuperAdminHoldsOnlyPlatformPermissions() {
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).hasSize(18).containsExactlyInAnyOrder(
                "backoffice.global-parameters.read", "notifications.categories.write",
                "notifications.templates.write", "notifications.triggers.write", "platform.access.read",
                "platform.access.write", "platform.account.read", "platform.account.write",
                "platform.base-packs.write", "platform.organization.read", "platform.organization.suspend",
                "platform.organization.write", "platform.pack.write", "platform.support.access",
                "platform.support.write", "platform.user-stats.read",
                "users.legal-terms.read", "users.legal-terms.write");
    }

    @Test
    void theDashboardCodesFollowTheirLegacyRolesAndNeverReachAStudent() {
        assertThat(FactoryPack.ADMIN.permissions()).contains(
                "users.stats.read", "accounting.economy.read", "accounting.cohort-economy.read");
        assertThat(FactoryPack.GESTOR.permissions()).contains("users.stats.read", "accounting.cohort-economy.read")
                .doesNotContain("accounting.economy.read");
        assertThat(FactoryPack.PROFESSOR.permissions()).contains("accounting.cohort-economy.read")
                .doesNotContain("users.stats.read", "accounting.economy.read");
        assertThat(FactoryPack.STUDENT.permissions()).doesNotContain("users.stats.read", "accounting.economy.read",
                "accounting.cohort-economy.read", "platform.user-stats.read");
    }

    @Test
    void theAuctionSettlementRecoveryStaysWithTheAdministrators() {
        assertThat(FactoryPack.ADMIN.permissions()).contains("market.auction-settlement.write");
        assertThat(FactoryPack.ORG_ADMIN.permissions()).contains("market.auction-settlement.write");
        for (FactoryPack pack : new FactoryPack[] {FactoryPack.STUDENT, FactoryPack.PROFESSOR, FactoryPack.GESTOR,
                FactoryPack.PLATFORM_SUPER_ADMIN}) {
            assertThat(pack.permissions()).doesNotContain("market.auction-settlement.write");
        }
    }

    @Test
    void theCourseOrganizationTotalsStayWithTheAdministratorsAndTheManagers() {
        for (FactoryPack pack : new FactoryPack[] {FactoryPack.ADMIN, FactoryPack.ORG_ADMIN, FactoryPack.GESTOR}) {
            assertThat(pack.permissions()).contains("course.stats.read");
        }
        for (FactoryPack pack : new FactoryPack[] {FactoryPack.STUDENT, FactoryPack.PROFESSOR,
                FactoryPack.PLATFORM_SUPER_ADMIN}) {
            assertThat(pack.permissions()).doesNotContain("course.stats.read");
        }
    }

    @Test
    void theRoleParityCodesReachTheRolesThatDevelopLetPass() {
        assertThat(FactoryPack.GESTOR.permissions()).contains(
                "llm.budget.write", "llm.calibration.write", "llm.golden-set.write",
                "llm.provider-credential.write", "llm.rag.write", "llm.rubric.write", "llm.skill.write");
        assertThat(FactoryPack.PROFESSOR.permissions()).contains("backoffice.reports.write");
        assertThat(FactoryPack.STUDENT.permissions()).contains("course.surveys.respond")
                .doesNotContain("course.surveys.read", "course.surveys.write", "course.invitations.read",
                        "course.institution.read", "course.git-installation.write");
        assertThat(FactoryPack.PROFESSOR.permissions())
                .doesNotContain("course.surveys.write", "course.professor-invitation.write");
        assertThat(FactoryPack.ADMIN.permissions())
                .contains("course.professor-invitation.write", "course.git-installation.write",
                        "course.invitations.write", "course.surveys.respond");
        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).doesNotContain(
                "course.surveys.read", "course.surveys.write", "backoffice.reports.write");
    }

    @Test
    void aRoleMapsToItsPackAndTheNewPacksAreNotRoles() {
        assertThat(FactoryPack.forRole("GESTOR")).isEqualTo(FactoryPack.GESTOR);
        assertThatThrownBy(() -> FactoryPack.forRole("ORG_ADMIN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactoryPack.forRole("PLATFORM_SUPER_ADMIN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactoryPack.forRole("NOBODY")).isInstanceOf(IllegalArgumentException.class);
    }

    private static Set<String> coursePermissions(FactoryPack pack) {
        return Set.copyOf(pack.permissions().stream().filter(code -> code.startsWith("course.")).toList());
    }
}
