package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RequestSummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.RequestQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Additive request reads scoped by effective permission and trusted organization. */
@Service
@Transactional(readOnly = true)
public class RequestCollectionService {
    /** Effective request-read permission. */
    private final ActorPermissions permissions;
    /** Authoritative request storage. */
    private final WhitelistRequestRepository requests;
    /** New-route paging defaults and bounds. */
    private final PaginationProperties pagination;

    /**
     * @param actorPermissions effective permission calculator
     * @param requestRepository request storage
     * @param properties paging configuration
     */
    public RequestCollectionService(ActorPermissions actorPermissions, WhitelistRequestRepository requestRepository,
                                    PaginationProperties properties) {
        permissions = actorPermissions;
        requests = requestRepository;
        pagination = properties;
    }

    /**
     * Lists filtered requests in the caller's persisted organization.
     * @param actor existing reviewer
     * @param parameters client query
     * @return filtered public request page
     */
    public CollectionPageResponse<WhitelistRequestResponse> list(UUID actor, MultiValueMap<String, String> parameters) {
        EffectivePermissionService.Snapshot effective = permissions.requireSnapshot(actor,
                UsersPermissions.WHITELIST_REQUESTS_READ);
        return list(effective.organizationId(), parameters, effective);
    }

    /**
     * Lists filtered requests in the trusted gateway organization scope.
     * @param actor authenticated account identifier
     * @param organizationId trusted gateway organization scope
     * @param parameters client query
     * @return filtered public request page
     */
    public CollectionPageResponse<WhitelistRequestResponse> list(UUID actor, UUID organizationId,
                                                                  MultiValueMap<String, String> parameters) {
        EffectivePermissionService.Snapshot effective = permissions.requireSnapshot(actor,
                UsersPermissions.WHITELIST_REQUESTS_READ);
        return list(organizationId, parameters, effective);
    }

    private CollectionPageResponse<WhitelistRequestResponse> list(UUID organizationId,
                                                                   MultiValueMap<String, String> parameters,
                                                                   EffectivePermissionService.Snapshot effective) {
        requireOrganizationScope(effective, organizationId);
        QueryParameters input = RequestQuery.input(parameters, true);
        var predicate = RequestQuery.predicate(input).and(organizationScope(organizationId));
        var page = RequestQuery.page(input, pagination.sizes());
        QueryPaging.preflight(page, () -> requests.count(predicate));
        return CollectionPageResponse.from(requests.findAll(predicate, page)
                .map(WhitelistRequestResponse::from));
    }

    /**
     * Aggregates visible requests in the caller's persisted organization.
     * @param actor existing reviewer
     * @param parameters the same filters as the page
     * @return whole-dataset counts in one read-only transaction
     */
    public RequestSummaryResponse summary(UUID actor, MultiValueMap<String, String> parameters) {
        EffectivePermissionService.Snapshot effective = permissions.requireSnapshot(actor,
                UsersPermissions.WHITELIST_REQUESTS_READ);
        return summary(effective.organizationId(), parameters, effective);
    }

    /**
     * Aggregates visible requests in the trusted gateway organization scope.
     * @param actor authenticated account identifier
     * @param organizationId trusted gateway organization scope
     * @param parameters client query
     * @return whole-dataset state counts
     */
    public RequestSummaryResponse summary(UUID actor, UUID organizationId, MultiValueMap<String, String> parameters) {
        EffectivePermissionService.Snapshot effective = permissions.requireSnapshot(actor,
                UsersPermissions.WHITELIST_REQUESTS_READ);
        return summary(organizationId, parameters, effective);
    }

    private RequestSummaryResponse summary(UUID organizationId, MultiValueMap<String, String> parameters,
                                           EffectivePermissionService.Snapshot effective) {
        requireOrganizationScope(effective, organizationId);
        Specification<WhitelistRequest> predicate = RequestQuery.predicate(RequestQuery.input(parameters, false))
                .and(organizationScope(organizationId));
        Map<RequestStatus, Long> counts = requests.countByStatus(predicate);
        long pending = counts.getOrDefault(RequestStatus.PENDING, 0L);
        long approved = counts.getOrDefault(RequestStatus.APPROVED, 0L);
        long rejected = counts.getOrDefault(RequestStatus.REJECTED, 0L);
        long expired = counts.getOrDefault(RequestStatus.EXPIRED, 0L);
        return new RequestSummaryResponse(pending + approved + rejected + expired, pending, approved, rejected, expired);
    }

    private static void requireOrganizationScope(EffectivePermissionService.Snapshot effective, UUID organizationId) {
        if (!Objects.equals(effective.organizationId(), organizationId)) {
            throw ApiException.routeNotFound();
        }
    }

    private static Specification<WhitelistRequest> organizationScope(UUID organizationId) {
        return (root, query, criteriaBuilder) -> organizationId == null
                ? criteriaBuilder.isNull(root.get("organizationId"))
                : criteriaBuilder.equal(root.get("organizationId"), organizationId);
    }
}
