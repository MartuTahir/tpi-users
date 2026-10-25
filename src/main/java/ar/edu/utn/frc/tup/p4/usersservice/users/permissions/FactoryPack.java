package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.HashSet;
import java.util.Set;

/**
 * The six system pack definitions. The four organization role packs
 * follow the organization package matrix. {@code ORG_ADMIN} shares the unified
 * {@code ADMIN} permission set and remains a distinct system marker for the
 * last-organization-administrator invariant. The platform pack is separate.
 */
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
            "Manages platform organizations and accounts.");

    /** Shared course cohort read permission. */
    private static final String COURSE_COHORT_READ = "course.cohort.read";

    /** Shared Market offer read permission. */
    private static final String MARKET_OFFER_READ = "market.offer.read";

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
        return union(commonOrganizationPermissions(), Set.of(
                "accounting.coins.read",
                "accounting.inventory.read",
                "accounting.inventory.write",
                "accounting.lives.read",
                "course.attendance.self",
                COURSE_COHORT_READ,
                "course.content.read",
                "course.enrollment.self",
                "course.progress.self",
                "course.surveys.respond",
                "engine-challenge.attempt.read",
                "engine-challenge.attempt.write",
                "engine-challenge.my-attempt.read",
                "engine-challenge.progress.read",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.evaluation.appeal",
                "market.assigned-market.read",
                "market.auction.bid",
                "market.auction.read",
                "market.goal.contribute",
                "market.goal.read",
                MARKET_OFFER_READ,
                "market.order.cancel",
                "market.order.purchase",
                "market.order.read",
                "market.order.stream",
                "market.store.read",
                "notifications.chat-directory.read",
                "notifications.chat.clear",
                "notifications.chat.use",
                "practical-challenge.attempt.read",
                "practical-challenge.attempt.write",
                "practical-challenge.challenge.read",
                "practical-challenge.correction.read",
                "practical-challenge.sokoban-move.write",
                "practical-challenge.sokoban.read",
                "practical-challenge.tutor.read",
                "practical-challenge.tutor.write",
                "practical-challenge.workspace.read",
                "practical-challenge.workspace.write",
                "roadmap.progress.self",
                "theoretical-challenge.attempt.read",
                "theoretical-challenge.attempt.write",
                "theoretical-challenge.telemetry.write"));
    }

    private static Set<String> professorPermissions() {
        return union(commonOrganizationPermissions(), Set.of(
                "accounting.cohort-economy.read",
                "backoffice.alerts.read",
                "backoffice.csat.read",
                "backoffice.parameter.read",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "community.content.moderate",
                "community.forum.write",
                "community.audit.read",
                "community.moderator.read",
                "community.moderator.write",
                "course.attendances.read",
                "course.attendance.write",
                "course.cohort.configure",
                COURSE_COHORT_READ,
                "course.cohort.write",
                "course.content.read",
                "course.content.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.enrollment.write",
                "course.enrollments.read",
                "course.git-installation.write",
                "course.groups.write",
                "course.institution.read",
                "course.invitations.read",
                "course.invitations.write",
                "course.surveys.read",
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
                "engine-challenge.marketplace.read",
                "engine-challenge.marketplace.share",
                "engine-challenge.progress.read",
                "llm.budget.write",
                "llm.calibrations.read",
                "llm.calibration.write",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.evaluation.write",
                "llm.generation.read",
                "llm.generation.write",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.moderation.read",
                "llm.moderation.write",
                "llm.provider-credential.read",
                "llm.provider-credential.write",
                "llm.rag.write",
                "llm.rubric.read",
                "llm.rubric.write",
                "llm.skill.read",
                "llm.skill.write",
                "market.assigned-market.read",
                "market.auction-management.read",
                "market.auction.read",
                "market.auction.write",
                "market.catalog-management.read",
                "market.chest.read",
                "market.chest.write",
                "market.goal-contributors.read",
                "market.goal.read",
                "market.goal.write",
                MARKET_OFFER_READ,
                "market.offer.write",
                "market.sales.read",
                "market.template.read",
                "notifications.broadcast.write",
                "notifications.chat-directory.read",
                "notifications.chat.clear",
                "notifications.chat.use",
                "notifications.external-group.manage",
                "notifications.ia-governance.acknowledge",
                "notifications.ia-governance.read",
                "notifications.moderation.read",
                "notifications.teacher-panel.read",
                "practical-challenge.assessment-evidence.read",
                "practical-challenge.attempt.read",
                "practical-challenge.authoring-copilot.read",
                "practical-challenge.authoring-copilot.write",
                "practical-challenge.bugfix-baseline.read",
                "practical-challenge.bugfix-baseline.write",
                "practical-challenge.challenge.read",
                "practical-challenge.challenge.write",
                "practical-challenge.code-review.read",
                "practical-challenge.code-review.write",
                "practical-challenge.correction.read",
                "practical-challenge.correction.requeue",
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
                "practical-challenge.sokoban-level.write",
                "practical-challenge.sokoban.read",
                "practical-challenge.workspace.read",
                "sandbox.execution.read",
                "sandbox.execution.regrade",
                "sandbox.statistics.read",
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
                "roadmap.badge.read",
                "roadmap.badge.write",
                "roadmap.challenge.read",
                "roadmap.graph.write",
                "roadmap.progress.read",
                "sandbox.dry-run.read",
                "sandbox.dry-run.write",
                "sandbox.grading-config.read",
                "sandbox.grading-profile.read",
                "sandbox.target-assignment.read",
                "sandbox.target-assignment.write",
                "users.directory.read",
                "users.whitelist-requests.write"));
    }

    private static Set<String> gestorPermissions() {
        return union(commonOrganizationPermissions(), Set.of(
                "accounting.cohort-economy.read",
                "backoffice.alerts.read",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "community.content.moderate",
                "community.forum.write",
                "community.audit.read",
                "community.moderator.read",
                "community.moderator.write",
                "course.attendances.read",
                "course.attendance.write",
                "course.cohort.configure",
                COURSE_COHORT_READ,
                "course.cohort.write",
                "course.content.read",
                "course.content.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.enrollment.write",
                "course.enrollments.read",
                "course.git-installation.write",
                "course.groups.write",
                "course.institution.read",
                "course.institution.write",
                "course.invitations.read",
                "course.invitations.write",
                "course.professor-invitation.write",
                "course.stats.read",
                "course.surveys.read",
                "course.surveys.write",
                "engine-challenge.attempt-queue.read",
                "engine-challenge.challenge.read",
                "engine-challenge.challenge.write",
                "engine-challenge.grade-roster.read",
                "engine-challenge.marketplace.read",
                "llm.budget.write",
                "llm.calibration.write",
                "llm.calibrations.read",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.moderation.read",
                "llm.provider-credential.read",
                "llm.provider-credential.write",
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
                "market.goal.read",
                "market.goal.write",
                "market.offer-status.write",
                MARKET_OFFER_READ,
                "market.offer.write",
                "market.order.purchase",
                "market.order.stream",
                "market.sales.read",
                "market.store.read",
                "market.template.read",
                "notifications.moderation-history.read",
                "notifications.moderation.read",
                "roadmap.challenge.read",
                "roadmap.graph.write",
                "roadmap.progress.read",
                "users.directory.read",
                "users.roles.write",
                "users.staff-invitations.write",
                "users.stats.read",
                "users.users.read",
                "users.users.write",
                "users.whitelist-requests.read",
                "users.whitelist-requests.resolve",
                "users.whitelist.read",
                "users.whitelist.write"));
    }

    private static Set<String> adminPermissions() {
        return union(commonOrganizationPermissions(), Set.of(
                "accounting.audit.read",
                "accounting.cohort-economy.read",
                "accounting.coins.read",
                "accounting.coins.reverse",
                "accounting.economy.read",
                "accounting.inventory.read",
                "accounting.lives.read",
                "accounting.reconciliation.read",
                "backoffice.alerts.read",
                "backoffice.alerts.write",
                "backoffice.csat.read",
                "backoffice.ingestion.read",
                "backoffice.llm.write",
                "backoffice.overview.read",
                "backoffice.parameter.read",
                "backoffice.parameters.write",
                "backoffice.reports.read",
                "backoffice.reports.write",
                "backoffice.settings.write",
                "community.content.moderate",
                "community.forum.write",
                "community.audit.read",
                "community.moderator.read",
                "community.moderator.write",
                COURSE_COHORT_READ,
                "course.cohort.write",
                "course.course-base.read",
                "course.course-base.write",
                "course.enrollments.read",
                "course.institution.read",
                "course.institution.write",
                "course.invitations.read",
                "course.stats.read",
                "course.surveys.read",
                "course.surveys.write",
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
                "engine-challenge.marketplace.read",
                "engine-challenge.marketplace.share",
                "engine-challenge.outbox.purge",
                "engine-challenge.outbox.read",
                "engine-challenge.progress.read",
                "llm.budget.write",
                "llm.catalog.read",
                "llm.consumption.read",
                "llm.calibrations.read",
                "llm.calibration.write",
                "llm.conversation.read",
                "llm.conversation.write",
                "llm.evaluation.write",
                "llm.generation.read",
                "llm.generation.write",
                "llm.golden-set.read",
                "llm.golden-set.write",
                "llm.moderation.read",
                "llm.moderation.write",
                "llm.policy.read",
                "llm.provider.read",
                "llm.provider-credential.read",
                "llm.provider-credential.write",
                "llm.rag.write",
                "llm.rubric.read",
                "llm.rubric.write",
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
                MARKET_OFFER_READ,
                "market.offer.write",
                "market.order.purchase",
                "market.order.stream",
                "market.sales.read",
                "market.store.read",
                "market.template.read",
                "notifications.broadcast.write",
                "notifications.chat-directory.read",
                "notifications.chat.clear",
                "notifications.dead-letter.manage",
                "notifications.directory.read",
                "notifications.external-group.manage",
                "notifications.ia-governance.acknowledge",
                "notifications.ia-governance.read",
                "notifications.mail-log.read",
                "notifications.moderation-history.read",
                "notifications.moderation.read",
                "notifications.retention.write",
                "notifications.support.manage",
                "notifications.teacher-panel.read",
                "practical-challenge.assessment-evidence.erase",
                "practical-challenge.review-mark.write",
                "roadmap.badge.read",
                "roadmap.badge.write",
                "roadmap.challenge.read",
                "roadmap.graph.rebuild",
                "roadmap.graph.write",
                "roadmap.progress.read",
                "sandbox.dry-run.read",
                "sandbox.execution.read",
                "sandbox.execution.regrade",
                "sandbox.target-assignment.read",
                "sandbox.target-assignment.write",
                "theoretical-challenge.anonymization.read",
                "theoretical-challenge.anonymization.write",
                "theoretical-challenge.correction.audit",
                "theoretical-challenge.integrity.read",
                "theoretical-challenge.integrity.write",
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
                "users.whitelist.write"));
    }

    private static Set<String> platformPermissions() {
        return Set.of(
                "backoffice.audit.read",
                "llm.catalog.write",
                "llm.consumption.write",
                "llm.policy.write",
                "llm.provider.write",
                "notifications.categories.write",
                "notifications.templates.write",
                "notifications.triggers.write",
                "platform.access.read",
                "platform.access.write",
                "platform.account.read",
                "platform.account.write",
                "platform.organization.read",
                "platform.organization.suspend",
                "platform.organization.write",
                "platform.pack.write",
                "platform.support.access",
                "platform.support.write",
                "platform.user-stats.read",
                "sandbox.pipeline-target.read",
                "sandbox.pipeline-target.write",
                "sandbox.grading-profile.write");
    }

    private static Set<String> commonOrganizationPermissions() {
        return Set.of(
                "accounting.accounts.read",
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
                COURSE_COHORT_READ,
                "engine-challenge.grade.read",
                "engine-challenge.node-attempt.read",
                "llm.budget.read",
                "llm.evaluation.read",
                "llm.rag.read",
                "roadmap.graph.read",
                "roadmap.ranking.read");
    }

    private static Set<String> union(Set<String> shared, Set<String> specific) {
        Set<String> permissions = new HashSet<>(shared);
        permissions.addAll(specific);
        return Set.copyOf(permissions);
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
