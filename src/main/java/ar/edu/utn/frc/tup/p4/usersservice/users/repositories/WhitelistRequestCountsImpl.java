package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;

import java.util.EnumMap;
import java.util.Map;

/** One database aggregation, without reimplementing the functional filters. */
public class WhitelistRequestCountsImpl implements WhitelistRequestCounts {
    /** Persistence context participating in the service's read-only transaction. */
    private final EntityManager entityManager;

    /** @param persistenceContext transactional persistence context */
    public WhitelistRequestCountsImpl(EntityManager persistenceContext) {
        entityManager = persistenceContext;
    }

    /** {@inheritDoc} */
    @Override
    public Map<RequestStatus, Long> countByStatus(Specification<WhitelistRequest> specification) {
        var builder = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = builder.createTupleQuery();
        Root<WhitelistRequest> root = query.from(WhitelistRequest.class);
        Path<RequestStatus> status = root.get("status");
        query.multiselect(status, builder.count(root)).where(specification.toPredicate(root, query, builder)).groupBy(status);
        Map<RequestStatus, Long> counts = new EnumMap<>(RequestStatus.class);
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            counts.put(row.get(0, RequestStatus.class), row.get(1, Long.class));
        }
        return counts;
    }
}
