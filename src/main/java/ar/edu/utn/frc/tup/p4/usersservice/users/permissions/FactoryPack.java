package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.text.Collator;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The six system pack definitions. The four organization role packs
 * follow the organization package matrix. {@code ORG_ADMIN} shares the unified
 * {@code ADMIN} permission set and remains a distinct system marker for the
 * last-organization-administrator invariant. The platform pack is separate.
 */
// Literal permission-code tables: one constant per code would hide the matrix.
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
public enum FactoryPack {

    /** Students. */
    STUDENT(AccountKind.ORGANIZATION, studentPermissions(), "Estudiante", "Student",
            "Consulta y entrega sus intentos y progreso.", "Reads and submits attempts and progress."),

    /** Professors. */
    PROFESSOR(AccountKind.ORGANIZATION, professorPermissions(), "Profesor", "Professor",
            "Consulta usuarios y gestiona capacidades docentes.", "Can read users and use professor capabilities."),

    /** Managers. */
    GESTOR(AccountKind.ORGANIZATION, gestorPermissions(), "Gestor", "Manager",
            "Gestiona usuarios docentes, roles e inclusiones.",
            "Manages staff accounts, roles, and whitelist entries."),

    /** Organization administrators. */
    ADMIN(AccountKind.ORGANIZATION, adminPermissions(), "Administrador", "Administrator",
            "Administra las cuentas y la configuración de la organización.",
            "Manages organization accounts and settings."),

    /** The administrator marker used by the last-administrator invariant. */
    ORG_ADMIN(AccountKind.ORGANIZATION, adminPermissions(), "Administrador de organización", "Organization admin",
            "Administra la organización y sus permisos de acceso.",
            "Manages the organization and its access permissions."),

    /** Operates the platform; held by platform accounts only. */
    PLATFORM_SUPER_ADMIN(AccountKind.PLATFORM, platformPermissions(),
            "Superadministrador de plataforma", "Platform super admin",
            "Administra organizaciones y cuentas de la plataforma.",
            "Manages platform organizations and accounts."),

    /** Looks at the platform without changing anything. */
    PLATFORM_VIEWER(AccountKind.PLATFORM, platformViewerPermissions(),
            "Solo lectura de plataforma", "Platform read-only",
            "Consulta organizaciones, cuentas y permisos de la plataforma, sin modificar nada.",
            "Reads platform organizations, accounts and permissions without changing anything.");

    /** The kind of account that may hold this pack. */
    private final AccountKind holder;

    /** The permissions of the pack. */
    private final Set<String> codes;

    /** Spanish display name. */
    private final String spanishName;

    /** English display name. */
    private final String englishName;

    /** Spanish explanation. */
    private final String spanishDescription;

    /** English explanation. */
    private final String englishDescription;

    FactoryPack(AccountKind accountKind, Set<String> permissionCodes, String nameEs, String nameEn,
                String descriptionEs, String descriptionEn) {
        this.holder = accountKind;
        this.codes = Set.copyOf(permissionCodes);
        this.spanishName = nameEs;
        this.englishName = nameEn;
        this.spanishDescription = descriptionEs;
        this.englishDescription = descriptionEn;
    }

    /** @return the Spanish display name */
    public String nameEs() {
        return spanishName;
    }

    /** @return the English display name */
    public String nameEn() {
        return englishName;
    }

    /** @return the Spanish description */
    public String descriptionEs() {
        return spanishDescription;
    }

    /** @return the English description */
    public String descriptionEn() {
        return englishDescription;
    }

    private static Set<String> studentPermissions() {
        return Set.of(
                "accounting.account-self.read",
                "accounting.coins-self.read",
                "accounting.inventory-self.read",
                "accounting.inventory-summary.read",
                "accounting.inventory.write",
                "accounting.lives-self.read",
                "community.answer.write",
                "community.author.read",
                "community.cohort.read",
                "community.comment.write",
                "community.content.hide",
                "community.post.read",
                "community.post.write",
                "community.report.read",
                "community.report.resolve",
                "community.report.write",
                "community.vote.write",
                "course.attendance.self",
                "course.cohort-parameters.read",
                "course.cohort.configure",
                "course.cohort.read",
                "course.cohort.write",
                "course.content-repository.write",
                "course.content.read",
                "course.enrollment.self",
                "course.enrollments.read",
                "course.progress.self",
                "course.section-settings.write",
                "course.surveys.respond",
                "engine-challenge.attempt-history.read",
                "engine-challenge.attempt.read",
                "engine-challenge.attempt.write",
                "engine-challenge.grade.read",
                "engine-challenge.my-attempt.read",
                "engine-challenge.node-attempt.read",
                "engine-challenge.progress.read",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.evaluation.appeal",
                "llm.my-budget.read",
                "llm.my-evaluation.read",
                "market.assigned-market.read",
                "market.auction.bid",
                "market.auction.read",
                "market.goal.contribute",
                "market.goal.read",
                "market.offer.read",
                "market.order.cancel",
                "market.order.purchase",
                "market.order.read",
                "market.order.stream",
                "market.store.read",
                "notifications.chat-directory.read",
                "notifications.chat-history.read",
                "notifications.chat.clear",
                "notifications.chat.use",
                "notifications.participant-directory.read",
                "practical-challenge.attempt-evaluation.write",
                "practical-challenge.attempt.read",
                "practical-challenge.attempt.write",
                "practical-challenge.challenge.read",
                "practical-challenge.correction.read",
                "practical-challenge.my-attempt.read",
                "practical-challenge.my-workspace.read",
                "practical-challenge.sokoban-move.write",
                "practical-challenge.sokoban.read",
                "practical-challenge.tutor.read",
                "practical-challenge.tutor.write",
                "practical-challenge.workspace.read",
                "practical-challenge.workspace.write",
                "roadmap.avatar.read",
                "roadmap.avatar.write",
                "roadmap.cohort-progress.read",
                "roadmap.course-roadmaps.read",
                "roadmap.graph.read",
                "roadmap.mentor.read",
                "roadmap.ranking.read",
                "roadmap.student-progress.read",
                "roadmap.student-progress.write",
                "theoretical-challenge.attempt.read",
                "theoretical-challenge.attempt.write",
                "theoretical-challenge.telemetry.write");
    }

    private static Set<String> professorPermissions() {
        return combine(professorPermissionsPart1(), professorPermissionsPart2());
    }

    private static Set<String> professorPermissionsPart1() {
        return Set.of(
                "accounting.accounts.read",
                "accounting.cohort-economy.read",
                "backoffice.alerts.read",
                "backoffice.alerts.write",
                "backoffice.csat.read",
                "backoffice.parameter.read",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "community.answer.write",
                "community.audit.read",
                "community.author.read",
                "community.cohort.read",
                "community.comment.write",
                "community.content.hide",
                "community.content.moderate",
                "community.forum.write",
                "community.moderator.read",
                "community.moderator.write",
                "community.post.read",
                "community.post.write",
                "community.report.read",
                "community.report.resolve",
                "community.report.write",
                "community.vote.write",
                "course.attendance.write",
                "course.attendances.read",
                "course.cohort-creation.write",
                "course.cohort-git.read",
                "course.cohort-parameters.read",
                "course.cohort-summary.read",
                "course.cohort.configure",
                "course.cohort.read",
                "course.cohort.write",
                "course.content-repository.write",
                "course.content.read",
                "course.content.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.effective-restrictions.read",
                "course.enrollment.write",
                "course.enrollments.read",
                "course.git-installation.write",
                "course.groups.write",
                "course.institution.read",
                "course.invitations.read",
                "course.invitations.write",
                "course.section-settings.write",
                "course.surveys.read",
                "engine-challenge.attempt-history.read",
                "engine-challenge.attempt-queue.read",
                "engine-challenge.attempt.annul",
                "engine-challenge.attempt.grade",
                "engine-challenge.attempt.read",
                "engine-challenge.attempt.reverse",
                "engine-challenge.challenge.copy",
                "engine-challenge.challenge.read",
                "engine-challenge.challenge.write",
                "engine-challenge.course-attempt.read",
                "engine-challenge.grade-roster.read",
                "engine-challenge.grade.read",
                "engine-challenge.marketplace.read",
                "engine-challenge.marketplace.share",
                "engine-challenge.node-attempt.read",
                "engine-challenge.progress.read",
                "llm.budget.read",
                "llm.budget.write",
                "llm.calibration.write",
                "llm.calibrations.read",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.course-agent.read",
                "llm.course-agent.write",
                "llm.evaluation.read",
                "llm.evaluation.write",
                "llm.generation.read",
                "llm.generation.write",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.personal-key.read",
                "llm.personal-key.write",
                "llm.provider-credential.read",
                "llm.provider-credential.write",
                "llm.rag.read",
                "llm.rag.write",
                "llm.rubric.read",
                "llm.rubric.write",
                "llm.skill.read",
                "llm.skill.write",
                "market.assigned-market.read",
                "market.auction-management.read",
                "market.auction.read");
    }

    private static Set<String> professorPermissionsPart2() {
        return Set.of(
                "market.auction.write",
                "market.catalog-management.read",
                "market.chest.read",
                "market.chest.write",
                "market.goal-contributors.read",
                "market.goal.read",
                "market.goal.write",
                "market.offer.read",
                "market.offer.write",
                "market.sales.read",
                "market.template.read",
                "notifications.broadcast.write",
                "notifications.challenge-publish.write",
                "notifications.chat-broadcast.write",
                "notifications.chat-directory.read",
                "notifications.chat-history.read",
                "notifications.chat.clear",
                "notifications.chat.use",
                "notifications.external-group.manage",
                "notifications.ia-governance.acknowledge",
                "notifications.ia-governance.read",
                "notifications.moderation.read",
                "notifications.participant-directory.read",
                "notifications.poll-voters.read",
                "notifications.retained-chat.read",
                "notifications.teacher-panel.read",
                "practical-challenge.assessment-evidence.read",
                "practical-challenge.attempt-evaluation.write",
                "practical-challenge.attempt.read",
                "practical-challenge.authoring-copilot.read",
                "practical-challenge.authoring-copilot.write",
                "practical-challenge.bugfix-baseline.read",
                "practical-challenge.bugfix-baseline.write",
                "practical-challenge.challenge-authoring.read",
                "practical-challenge.challenge.read",
                "practical-challenge.challenge.write",
                "practical-challenge.code-review.read",
                "practical-challenge.code-review.write",
                "practical-challenge.correction.read",
                "practical-challenge.correction.requeue",
                "practical-challenge.course-attempt-summary.read",
                "practical-challenge.git-authorization.read",
                "practical-challenge.git-authorization.write",
                "practical-challenge.grade-adjustment.read",
                "practical-challenge.grade-adjustment.write",
                "practical-challenge.refactoring-baseline.read",
                "practical-challenge.refactoring-baseline.write",
                "practical-challenge.reference-solution.read",
                "practical-challenge.reference-solution.write",
                "practical-challenge.regrade.read",
                "practical-challenge.regrade.write",
                "practical-challenge.review-mark.write",
                "practical-challenge.rubric.read",
                "practical-challenge.rubric.write",
                "practical-challenge.sokoban-authoring.read",
                "practical-challenge.sokoban-level.write",
                "practical-challenge.workspace-status.read",
                "practical-challenge.workspace.read",
                "roadmap.badges.read",
                "roadmap.badges.write",
                "roadmap.challenge-pool.read",
                "roadmap.challenge-window.read",
                "roadmap.cohort-progress.read",
                "roadmap.course-roadmaps.read",
                "roadmap.course-roadmaps.write",
                "roadmap.dashboard.read",
                "roadmap.graph-tools.read",
                "roadmap.graph.read",
                "roadmap.graph.write",
                "roadmap.mentor.read",
                "roadmap.mentor.write",
                "roadmap.ranking.read",
                "roadmap.students-progress.read",
                "sandbox.dry-run.read",
                "sandbox.dry-run.write",
                "sandbox.execution.read",
                "sandbox.execution.regrade",
                "sandbox.grading-config.read",
                "sandbox.grading-profile.read",
                "sandbox.statistics.read",
                "sandbox.target-assignment.read",
                "sandbox.target-assignment.write",
                "theoretical-challenge.content.read",
                "theoretical-challenge.content.write",
                "theoretical-challenge.correction.read",
                "theoretical-challenge.correction.write",
                "theoretical-challenge.integrity.read",
                "theoretical-challenge.integrity.write",
                "theoretical-challenge.item.export",
                "theoretical-challenge.item.read",
                "theoretical-challenge.item.write",
                "theoretical-challenge.marketplace.read",
                "theoretical-challenge.marketplace.write",
                "users.cohort-student-profile.read",
                "users.directory.read",
                "users.whitelist-requests.write");
    }

    private static Set<String> gestorPermissions() {
        return Set.of(
                "accounting.accounts.read",
                "accounting.cohort-economy.read",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "community.answer.write",
                "community.audit.read",
                "community.author.read",
                "community.cohort-oversight.read",
                "community.cohort.read",
                "community.comment.write",
                "community.content.hide",
                "community.content.moderate",
                "community.forum.write",
                "community.moderator.read",
                "community.moderator.write",
                "community.post.read",
                "community.post.write",
                "community.report.read",
                "community.report.resolve",
                "community.report.write",
                "community.vote.write",
                "course.attendance.write",
                "course.attendances.read",
                "course.cohort-creation.write",
                "course.cohort-git.read",
                "course.cohort-parameters.read",
                "course.cohort-professors.read",
                "course.cohort-summary.read",
                "course.cohort.configure",
                "course.cohort.read",
                "course.cohort.write",
                "course.content-repository.write",
                "course.content.read",
                "course.content.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.effective-restrictions.read",
                "course.enrollment.write",
                "course.enrollments.read",
                "course.git-installation.write",
                "course.groups.write",
                "course.institution.read",
                "course.institution.write",
                "course.invitations.read",
                "course.invitations.write",
                "course.cohort-management.write",
                "course.cohort-lifecycle.write",
                "course.memberships.replay",
                "course.professor-invitation.write",
                "course.section-availabilities.replay",
                "course.section-settings.write",
                "course.stats.read",
                "course.surveys.read",
                "course.surveys.write",
                "engine-challenge.attempt-history.read",
                "engine-challenge.attempt-queue.read",
                "engine-challenge.challenge.read",
                "engine-challenge.challenge.write",
                "engine-challenge.course-attempt.read",
                "engine-challenge.grade-roster.read",
                "engine-challenge.grade.read",
                "engine-challenge.marketplace.read",
                "engine-challenge.node-attempt.read",
                "engine-challenge.progress.read",
                "llm.budget.read",
                "llm.budget.write",
                "llm.calibration.write",
                "llm.calibrations.read",
                "llm.course-agent.read",
                "llm.course-agent.write",
                "llm.evaluation.read",
                "llm.evaluation.write",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.personal-key.read",
                "llm.personal-key.write",
                "llm.provider-credential.read",
                "llm.provider-credential.write",
                "llm.rag.read",
                "llm.rag.write",
                "llm.rubric.read",
                "llm.rubric.write",
                "llm.skill.read",
                "llm.skill.write",
                "market.auction-management.read",
                "market.auction.read",
                "market.auction.write",
                "market.catalog-management.read",
                "market.chest.read",
                "market.chest.write",
                "market.goal.write",
                "market.offer-status.write",
                "market.offer.read",
                "market.offer.write",
                "market.order.purchase",
                "market.order.stream",
                "market.platform-sales.read",
                "market.sales.read",
                "market.store.read",
                "market.template.read",
                "notifications.chat-history.read",
                "notifications.chat.clear",
                "notifications.moderation-history.read",
                "notifications.moderation.read",
                "practical-challenge.course-attempt-summary.read",
                "roadmap.badges.read",
                "roadmap.badges.write",
                "roadmap.challenge-pool.read",
                "roadmap.cohort-progress.read",
                "roadmap.cohort.read",
                "roadmap.cohort.write",
                "roadmap.course-roadmaps.read",
                "roadmap.course-roadmaps.write",
                "roadmap.dashboard.read",
                "roadmap.graph-tools.read",
                "roadmap.graph.read",
                "roadmap.graph.write",
                "roadmap.mentor.read",
                "roadmap.mentor.write",
                "roadmap.ranking.read",
                "theoretical-challenge.item.export",
                "theoretical-challenge.item.read",
                "theoretical-challenge.item.write",
                "theoretical-challenge.marketplace.read",
                "theoretical-challenge.marketplace.write",
                "users.directory.read",
                "users.roles.write",
                "users.staff-invitations.write",
                "users.stats.read",
                "users.users.read",
                "users.users.write",
                "users.whitelist-requests.read",
                "users.whitelist-requests.resolve",
                "users.whitelist.read",
                "users.whitelist.write");
    }

    private static Set<String> adminPermissions() {
        return combine(adminPermissionsPart1(), adminPermissionsPart2());
    }

    private static Set<String> adminPermissionsPart1() {
        return Set.of(
                "accounting.accounts.read",
                "accounting.audit.read",
                "accounting.cohort-economy.read",
                "accounting.coins.read",
                "accounting.coins.reverse",
                "accounting.economy.read",
                "accounting.inventory-summary.read",
                "accounting.inventory.read",
                "accounting.lives.read",
                "accounting.reconciliation.read",
                "backoffice.alert-history.read",
                "backoffice.alert-management.write",
                "backoffice.alerts.read",
                "backoffice.alerts.write",
                "backoffice.audit.read",
                "backoffice.csat-platform.read",
                "backoffice.csat.read",
                "backoffice.git.write",
                "backoffice.ingestion.read",
                "backoffice.llm.write",
                "backoffice.org-reports.read",
                "backoffice.overview.read",
                "backoffice.parameter.read",
                "backoffice.parameters.write",
                "backoffice.report-contracts.read",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "backoffice.settings.write",
                "community.answer.write",
                "community.audit.read",
                "community.author.read",
                "community.cohort-oversight.read",
                "community.cohort.read",
                "community.comment.write",
                "community.content.hide",
                "community.content.moderate",
                "community.forum.write",
                "community.moderator.read",
                "community.moderator.write",
                "community.post.read",
                "community.post.write",
                "community.report.read",
                "community.report.resolve",
                "community.report.write",
                "community.vote.write",
                "course.attendances.read",
                "course.attendance.self",
                "course.attendance.write",
                "course.cohort-archive.write",
                "course.cohort-content.write",
                "course.cohort-management.write",
                "course.cohort-scope.read",
                "course.cohort-lifecycle.write",
                "course.cohort-creation.write",
                "course.cohort-git.read",
                "course.cohort-parameters.read",
                "course.cohort-professors.read",
                "course.cohort-summary.read",
                "course.cohort.configure",
                "course.cohort.read",
                "course.cohort.write",
                "course.content-audit.read",
                "course.content-repository.write",
                "course.content.read",
                "course.content.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.effective-restrictions.read",
                "course.enrollment.self",
                "course.enrollment.write",
                "course.enrollments.read",
                "course.git-installation.write",
                "course.groups.write",
                "course.institution.read",
                "course.institution.write",
                "course.interactive-html.write",
                "course.invitations.read",
                "course.invitations.write",
                "course.memberships.replay",
                "course.professor-invitation.write",
                "course.progress.self",
                "course.section-availabilities.replay",
                "course.section-settings.write",
                "course.stats.read",
                "course.surveys.read",
                "course.surveys.resend",
                "course.surveys.respond",
                "course.surveys.write",
                "engine-challenge.attempt-history.read",
                "engine-challenge.attempt-queue.read",
                "engine-challenge.attempt.annul",
                "engine-challenge.attempt.grade",
                "engine-challenge.attempt.read",
                "engine-challenge.attempt.reverse",
                "engine-challenge.challenge.copy",
                "engine-challenge.challenge.read",
                "engine-challenge.challenge.write",
                "engine-challenge.course-attempt.read",
                "engine-challenge.grade-revision.admin",
                "engine-challenge.grade-roster.read",
                "engine-challenge.grade.read",
                "engine-challenge.marketplace.read",
                "engine-challenge.marketplace.share",
                "engine-challenge.node-attempt.read",
                "engine-challenge.outbox.purge",
                "engine-challenge.outbox.read",
                "engine-challenge.progress.read",
                "llm.budget-admin.write",
                "llm.budget.read",
                "llm.budget.write",
                "llm.calibration-admin.read",
                "llm.calibration-admin.write",
                "llm.calibration.write",
                "llm.calibrations.read",
                "llm.catalog.read",
                "llm.catalog.write",
                "llm.consumption.read",
                "llm.consumption.write",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.course-admin.write",
                "llm.course-ai.read",
                "llm.course-ai.write",
                "llm.evaluation.read",
                "llm.evaluation.write",
                "llm.generation.read",
                "llm.generation.write",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.moderation.read",
                "llm.moderation.write",
                "llm.policy.read",
                "llm.policy.write",
                "llm.provider-credential.read");
    }

    private static Set<String> adminPermissionsPart2() {
        return Set.of(
                "llm.provider-credential.write",
                "llm.provider.read",
                "llm.provider.write",
                "llm.rag-admin.read",
                "llm.rag-admin.write",
                "llm.rag.read",
                "llm.rag.write",
                "llm.rubric-template.read",
                "llm.rubric-template.write",
                "llm.rubric.read",
                "llm.rubric.write",
                "llm.skill-admin.write",
                "llm.skill.read",
                "llm.skill.write",
                "market.auction-management.read",
                "market.auction-settlement.write",
                "market.auction.read",
                "market.auction.write",
                "market.catalog-management.read",
                "market.chest.read",
                "market.chest.write",
                "market.goal-contributors.read",
                "market.goal.read",
                "market.goal.write",
                "market.offer-status.write",
                "market.offer.read",
                "market.offer.write",
                "market.order.purchase",
                "market.order.stream",
                "market.platform-sales.read",
                "market.sales.read",
                "market.store.read",
                "market.template.read",
                "notifications.broadcast.write",
                "notifications.chat-broadcast.write",
                "notifications.chat-directory.read",
                "notifications.chat-history.read",
                "notifications.chat.clear",
                "notifications.course-room.reconcile",
                "notifications.dead-letter.manage",
                "notifications.directory.read",
                "notifications.external-group.manage",
                "notifications.ia-governance.acknowledge",
                "notifications.ia-governance.read",
                "notifications.mail-log.read",
                "notifications.moderation-history.read",
                "notifications.moderation.read",
                "notifications.poll-voters.read",
                "notifications.retained-chat.read",
                "notifications.retention.read",
                "notifications.retention.write",
                "notifications.support.manage",
                "notifications.teacher-panel.read",
                "practical-challenge.assessment-evidence.erase",
                "practical-challenge.course-attempt-summary.read",
                "practical-challenge.review-mark.write",
                "roadmap.badges.read",
                "roadmap.badges.write",
                "roadmap.challenge-pool.read",
                "roadmap.challenge-window.read",
                "roadmap.cohort-admin.read",
                "roadmap.cohort-progress.read",
                "roadmap.cohort.read",
                "roadmap.cohort.write",
                "roadmap.course-roadmaps.read",
                "roadmap.course-roadmaps.write",
                "roadmap.dashboard.read",
                "roadmap.graph-tools.read",
                "roadmap.graph.read",
                "roadmap.graph.write",
                "roadmap.maintenance.write",
                "roadmap.mentor.read",
                "roadmap.mentor.write",
                "roadmap.ranking.read",
                "roadmap.student-progress.write",
                "roadmap.students-progress.read",
                "sandbox.dry-run.read",
                "sandbox.execution.read",
                "sandbox.execution.regrade",
                "sandbox.grading-profile.write",
                "sandbox.pipeline-target.read",
                "sandbox.pipeline-target.write",
                "sandbox.target-assignment.read",
                "sandbox.target-assignment.write",
                "theoretical-challenge.anonymization.read",
                "theoretical-challenge.anonymization.write",
                "theoretical-challenge.correction.audit",
                "theoretical-challenge.integrity.audit",
                "theoretical-challenge.integrity.read",
                "theoretical-challenge.integrity.write",
                "theoretical-challenge.item.audit",
                "theoretical-challenge.item.export",
                "users.access-history.read",
                "users.access.read",
                "users.access.write",
                "users.audit.read",
                "users.directory.read",
                "users.invitations.write",
                "users.organization.read",
                "users.organization.write",
                "users.pack.read",
                "users.pack.write",
                "users.roles.write",
                "users.staff-invitations.write",
                "users.stats.read",
                "users.users.create",
                "users.users.read",
                "users.users.write",
                "users.whitelist-requests.read",
                "users.whitelist-requests.resolve",
                "users.whitelist.read",
                "users.whitelist.write");
    }

    // Only what the super administrator can read: no code that changes anything.
    private static Set<String> platformViewerPermissions() {
        return Set.of(
                "backoffice.global-parameters.read",
                "platform.access.read",
                "platform.account.read",
                "platform.organization.read",
                "platform.user-stats.read");
    }

    private static Set<String> platformPermissions() {
        return Set.of(
                "backoffice.global-parameters.read",
                "notifications.categories.write",
                "notifications.templates.write",
                "notifications.triggers.write",
                "platform.access.read",
                "platform.access.write",
                "platform.account.read",
                "platform.account.write",
                "platform.base-packs.write",
                "platform.organization.read",
                "platform.organization.suspend",
                "platform.organization.write",
                "platform.pack.write",
                "platform.support.access",
                "platform.support.write",
                "platform.user-stats.read",
                "users.legal-terms.read",
                "users.legal-terms.write");
    }

    private static Set<String> combine(Set<String> first, Set<String> second) {
        Set<String> combined = new HashSet<>(first);
        combined.addAll(second);
        return Set.copyOf(combined);
    }

    /**
     * Returns the kind of account that may hold this pack.
     *
     * @return organization for the role packs and {@code ORG_ADMIN}, platform
     *     for {@code PLATFORM_SUPER_ADMIN}
     */
    public AccountKind kind() {
        return holder;
    }

    /**
     * Returns the permissions of the pack.
     *
     * @return an immutable set
     */
    public Set<String> permissions() {
        return codes;
    }

    /**
     * Tells whether a name is what a system pack shows to one kind of account.
     * Case and accents do not count.
     *
     * @param name the name to compare
     * @param kind the kind of account that sees the system packs
     * @return {@code true} when a system pack of that kind shows that name
     */
    public static boolean isDisplayName(String name, AccountKind kind) {
        Collator collator = Collator.getInstance(Locale.ROOT);
        collator.setStrength(Collator.PRIMARY);
        return Arrays.stream(values()).filter(pack -> pack.holder == kind)
                .anyMatch(pack -> collator.equals(name, pack.spanishName) || collator.equals(name, pack.englishName));
    }

    /**
     * Returns the pack selected by an organization role label.
     *
     * @param role the role name: STUDENT, PROFESSOR, GESTOR or ADMIN
     * @return the matching role pack
     * @throws IllegalArgumentException for any other name
     */
    public static FactoryPack forRole(String role) {
        FactoryPack pack = valueOf(role);
        if (pack == ORG_ADMIN || pack == PLATFORM_SUPER_ADMIN) {
            throw new IllegalArgumentException(role + " is not a role");
        }
        return pack;
    }
}
