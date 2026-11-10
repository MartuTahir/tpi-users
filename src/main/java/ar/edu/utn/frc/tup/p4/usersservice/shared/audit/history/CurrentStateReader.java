package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Reads the current row of an audited table, filtered like the history tables
 * are. A history row is the state a row had before an update, so the state the
 * row has now, and who wrote it, is only in the row itself.
 *
 * <p>Logically deleted rows are read too: that is how a deactivation, and who
 * made it, shows up.
 */
@Component
@Transactional(readOnly = true)
@SuppressWarnings("PMD.CommentSize")
public class CurrentStateReader {

    /** Persistence context the rows are read through. */
    private final EntityManager entityManager;

    /**
     * Creates the reader.
     *
     * @param persistenceContext persistence context to read through
     */
    public CurrentStateReader(EntityManager persistenceContext) {
        this.entityManager = persistenceContext;
    }

    /**
     * The newest matching rows and how many match in all.
     *
     * @param rows the newest matching rows, newest first
     * @param total how many rows match
     * @param <E> the audited entity type
     */
    public record Found<E>(List<E> rows, long total) { }

    /**
     * Reads the newest rows that match a filter.
     *
     * @param type the audited entity
     * @param filter the search filters; the entity kinds are not looked at
     * @param limit most rows to return
     * @param scoped whether the entity belongs to organizations; platform-only entities are not cut
     * @param organizationId organization of the caller, or null for the platform's own rows
     * @param <E> the audited entity type
     * @return the newest matching rows, newest first, and how many match
     */
    public <E extends BaseAuditableEntity> Found<E> read(Class<E> type, AuditFilter filter, int limit,
                                                         boolean scoped, UUID organizationId) {
        CriteriaBuilder builder = entityManager.getCriteriaBuilder();

        CriteriaQuery<E> rowsQuery = builder.createQuery(type);
        Root<E> rowsRoot = rowsQuery.from(type);
        rowsQuery.select(rowsRoot)
                .where(predicates(builder, rowsRoot, filter, scoped, organizationId))
                .orderBy(builder.desc(rowsRoot.get("updatedAt")));
        List<E> rows = entityManager.createQuery(rowsQuery).setMaxResults(limit).getResultList();

        CriteriaQuery<Long> countQuery = builder.createQuery(Long.class);
        Root<E> countRoot = countQuery.from(type);
        countQuery.select(builder.count(countRoot)).where(predicates(builder, countRoot, filter, scoped, organizationId));
        long total = entityManager.createQuery(countQuery).getSingleResult();

        return new Found<>(rows, total);
    }

    /**
     * Reads the current rows of an audited table by their ids, deleted or not.
     *
     * @param type the audited entity
     * @param ids ids of the rows
     * @param <E> the audited entity type
     * @return the rows that exist, in no particular order
     */
    public <E extends BaseAuditableEntity> List<E> findAll(Class<E> type, Collection<UUID> ids) {
        CriteriaBuilder builder = entityManager.getCriteriaBuilder();
        CriteriaQuery<E> query = builder.createQuery(type);
        Root<E> root = query.from(type);
        query.select(root).where(root.get("id").in(ids));
        return entityManager.createQuery(query).getResultList();
    }

    private Predicate[] predicates(CriteriaBuilder builder, Root<?> root, AuditFilter filter,
                                   boolean scoped, UUID organizationId) {
        List<Predicate> predicates = new ArrayList<>();
        OrganizationScope.restrict(predicates, builder, root, scoped, organizationId);
        if (filter.entityId() != null) {
            predicates.add(builder.equal(root.get("id"), filter.entityId()));
        }
        if (filter.actor() != null) {
            predicates.add(builder.equal(root.get("lastUpdatedUser"), filter.actor()));
        }
        if (filter.from() != null) {
            predicates.add(builder.greaterThanOrEqualTo(root.get("updatedAt"), filter.from()));
        }
        if (filter.to() != null) {
            predicates.add(builder.lessThan(root.get("updatedAt"), filter.to()));
        }
        return predicates.toArray(new Predicate[0]);
    }
}
