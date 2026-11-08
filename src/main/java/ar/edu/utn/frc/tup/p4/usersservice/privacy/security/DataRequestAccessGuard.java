package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolutionTier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Decides who may touch a request. The answer for somebody else's request is
 * always 404 (anti-enumeration); the requester acting on their own request as
 * an admin is 403, and the person's own endpoints only ever see their own.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Component
public class DataRequestAccessGuard {

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** @param repository stored requests */
    public DataRequestAccessGuard(DataRequestRepository repository) {
        this.requests = repository;
    }

    /**
     * For the person's endpoints: the request must be theirs.
     *
     * @param actorId the person
     * @param id      the request
     * @return the request
     */
    public DataRequest ofPerson(UUID actorId, UUID id) {
        return requests.find(id).filter(r -> r.userId().equals(actorId)).orElseThrow(
                DataRequestAccessGuard::notFound);
    }

    /**
     * For organization admin endpoints. The request must be of the caller's
     * organization and of the ORGANIZATION tier; requests of organization
     * admins live in the platform tier and are invisible here.
     *
     * @param actorId        the admin
     * @param organizationId the admin's gateway-validated organization
     * @param id             the request
     * @return the request
     */
    public DataRequest forOrganization(UUID actorId, UUID organizationId, UUID id) {
        DataRequest request = requests.find(id)
                .filter(r -> r.tier() == ResolutionTier.ORGANIZATION
                        && r.scopeKey().equals(PrivacyScope.key(organizationId)))
                .orElseThrow(DataRequestAccessGuard::notFound);
        return notOwn(actorId, request);
    }

    /**
     * For platform endpoints. The organization comes from the request row,
     * never from a header; only PLATFORM and PLATFORM_PEER requests qualify.
     *
     * @param actorId the platform account
     * @param id      the request
     * @return the request
     */
    public DataRequest forPlatform(UUID actorId, UUID id) {
        DataRequest request = requests.find(id)
                .filter(r -> r.tier() != ResolutionTier.ORGANIZATION)
                .orElseThrow(DataRequestAccessGuard::notFound);
        return notOwn(actorId, request);
    }

    /**
     * @param actorId the person acting
     * @param request the request
     * @return the request, when the actor is not its owner
     */
    public DataRequest notOwn(UUID actorId, DataRequest request) {
        if (request.userId().equals(actorId)) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_OWN, "Own request",
                    "Nobody acts on their own request.", Map.of());
        }
        return request;
    }

    private static ApiException notFound() {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                "No such data request.", Map.of());
    }
}
