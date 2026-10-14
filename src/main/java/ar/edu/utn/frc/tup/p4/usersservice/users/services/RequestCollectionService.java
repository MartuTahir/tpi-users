package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RequestSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.RequestQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.UUID;

/** Additive request reads using the existing ADMIN/GESTOR review boundary. */
@Service
@Transactional(readOnly = true)
public class RequestCollectionService {
    /** Persisted caller roles. */
    private final UserRepository users;
    /** Authoritative request storage. */
    private final WhitelistRequestRepository requests;
    /** New-route paging defaults and bounds. */
    private final PaginationProperties pagination;

    /**
     * @param userRepository caller storage
     * @param requestRepository request storage
     * @param properties paging configuration
     */
    public RequestCollectionService(UserRepository userRepository, WhitelistRequestRepository requestRepository,
                                    PaginationProperties properties) {
        users = userRepository;
        requests = requestRepository;
        pagination = properties;
    }

    /**
     * @param actor existing reviewer
     * @param parameters client query
     * @return filtered public request page
     */
    public CollectionPageResponse<WhitelistRequestResponse> list(UUID actor, MultiValueMap<String, String> parameters) {
        requireReviewer(actor);
        QueryParameters input = RequestQuery.input(parameters, true);
        return CollectionPageResponse.from(requests.findAll(RequestQuery.predicate(input), RequestQuery.page(input, pagination.sizes()))
                .map(WhitelistRequestResponse::from));
    }

    /**
     * @param actor existing reviewer
     * @param parameters the same filters as the page
     * @return whole-dataset counts in one read-only transaction
     */
    public RequestSummaryResponse summary(UUID actor, MultiValueMap<String, String> parameters) {
        requireReviewer(actor);
        Specification<WhitelistRequest> predicate = RequestQuery.predicate(RequestQuery.input(parameters, false));
        long pending = count(predicate, RequestStatus.PENDING);
        long approved = count(predicate, RequestStatus.APPROVED);
        long rejected = count(predicate, RequestStatus.REJECTED);
        long expired = count(predicate, RequestStatus.EXPIRED);
        return new RequestSummaryResponse(pending + approved + rejected + expired, pending, approved, rejected, expired);
    }

    private long count(Specification<WhitelistRequest> predicate, RequestStatus status) {
        return requests.count(predicate.and((root, query, cb) -> cb.equal(root.get("status"), status)));
    }

    private void requireReviewer(UUID actorId) {
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.GESTOR) {
            throw ApiException.accessDenied();
        }
    }
}
