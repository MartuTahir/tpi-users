package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.util.List;
import java.util.UUID;

/**
 * How the audit log is cut by organization. A kind is either organization-scoped
 * (its rows carry an {@code organizationId}, null for the platform's own) or
 * platform-only (service clients, platform and legal settings: no organization
 * owns them). An organization caller sees only the rows of its own organization
 * and never a platform-only kind; the platform caller (no organization) sees
 * the platform's own rows and every platform-only kind.
 */
@SuppressWarnings("PMD.CommentSize")
final class OrganizationScope {

    /** Attribute that holds the organization on audited rows and their history rows. */
    static final String ATTRIBUTE = "organizationId";

    private OrganizationScope() {
        // Static helpers only.
    }

    /**
     * Tells whether a kind is invisible to the caller.
     *
     * @param scoped whether the kind belongs to organizations
     * @param organizationId organization of the caller, or null for the platform
     * @return true for a platform-only kind asked by an organization caller
     */
    static boolean hidden(boolean scoped, UUID organizationId) {
        return !scoped && organizationId != null;
    }

    /**
     * Adds the organization predicate of an organization-scoped kind.
     *
     * @param into predicates of the query
     * @param builder criteria builder
     * @param root root of the audited or history row
     * @param scoped whether the kind belongs to organizations; platform-only kinds add nothing
     * @param organizationId organization of the caller, or null for the platform's own rows
     */
    static void restrict(List<Predicate> into, CriteriaBuilder builder, Root<?> root,
                         boolean scoped, UUID organizationId) {
        if (!scoped) {
            return;
        }
        into.add(organizationId == null
                ? builder.isNull(root.get(ATTRIBUTE))
                : builder.equal(root.get(ATTRIBUTE), organizationId));
    }
}
