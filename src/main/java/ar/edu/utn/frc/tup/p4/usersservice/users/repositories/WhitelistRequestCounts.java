package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Map;

/** Grouped request counts using the same predicates as collection pages. */
public interface WhitelistRequestCounts {
    /**
     * @param specification complete collection filter
     * @return persisted states present in the filtered population and their counts
     */
    Map<RequestStatus, Long> countByStatus(Specification<WhitelistRequest> specification);
}
