package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.DueRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** Short audited expiration transactions, independent of the Redis lease. */
@Service
public class WhitelistRequestExpirationService {

    /** Source of due requests and their row locks. */
    private final WhitelistRequestRepository requests;

    /** Immutable per-request deadline policy. */
    private final WhitelistRequestProperties properties;

    /** Existing UTC clock used for creation and human-resolution guards. */
    private final Clock clock;

    /** Parameters Backoffice can change; the request lifetime is one of them. */
    private final DynamicParameters dynamicParameters;

    /**
     * @param repository source of requests
     * @param requestProperties configured deadline policy
     * @param requestClock existing UTC clock
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public WhitelistRequestExpirationService(WhitelistRequestRepository repository,
                                             WhitelistRequestProperties requestProperties, Clock requestClock,
                                             DynamicParameters dynamicParametersCache) {
        this.requests = repository;
        this.properties = requestProperties;
        this.clock = requestClock;
        this.dynamicParameters = dynamicParametersCache;
    }

    /**
     * Initializes one immutable deadline using the current runtime policy.
     * @param email normalized requested email
     * @param requester requester identifier
     * @param reason justification
     * @return a new pending entity to persist in the caller's transaction
     */
    public WhitelistRequest newRequest(String email, UUID requester, String reason) {
        return newRequest(null, email, requester, reason);
    }

    /**
     * Creates a request in the supplied organization or platform namespace.
     * @param email the account email address.
     * @param organizationId the organization identifier that scopes the operation.
     * @param reason the request reason.
     * @param requester the account that submitted the request.
     * @return the new pending request identifier
     */
    public WhitelistRequest newRequest(UUID organizationId, String email, UUID requester, String reason) {
        Instant now = clock.instant();
        return WhitelistRequest.createForOrganization(organizationId, email, requester, reason,
                now, now.plus(dynamicParameters.whitelistRequestExpiration()));
    }

    /**
     * @param request request checked after acquiring its row lock
     * @return whether its deadline has elapsed, independently of persisted status
     */
    public boolean isDue(WhitelistRequest request) {
        return request.isDue(clock.instant());
    }

    /**
     * Applies renewal expiration inside the caller's existing transaction.
     * @param request locked pending request
     * @return whether its deadline allowed expiration
     */
    public boolean expireIfDue(WhitelistRequest request) {
        Instant now = clock.instant();
        if (!request.isDue(now)) {
            return false;
        }
        request.expire(now);
        return true;
    }

    /**
     * Returns bounded candidates without holding row locks across a whole cycle.
     * @param now expiration cutoff
     * @param after last attempted request, or null at the start and on wraparound
     * @param batchSize maximum number of candidates
     * @return candidates, rechecked inside each expiration transaction
     */
    @Transactional(readOnly = true)
    public List<DueRequest> findDue(Instant now, DueRequest after, int batchSize) {
        return requests.findDue(now, after == null ? null : after.expiresAt(),
                after == null ? null : after.id(), Limit.of(batchSize));
    }

    /**
     * Claims and expires a row atomically with its Hibernate history snapshot.
     * @param id candidate identifier
     * @param now expiration cutoff
     * @return whether this call expired a still-pending row
     */
    @Transactional
    public boolean expire(UUID id, Instant now) {
        return requests.findDueByIdForUpdate(id, now).map(request -> {
            request.expire(now);
            requests.saveAndFlush(request);
            return true;
        }).orElse(false);
    }
}
