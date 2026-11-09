package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AdminRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DataRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.IdentityBlock;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.SummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.export.AccessExportService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.rectification.RectificationService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.DataRequestAccessGuard;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What an admin does with requests: inbox, detail and the resolver actions.
 * The same code serves the organization and the platform; only the {@link Actor}
 * differs. Platform endpoints never use the organization header: the scope
 * comes from the request row.
 *
 * <p>Every action runs in this order: access guard (404 or 403), eligibility
 * (re-evaluated each time), TOTP present, then password and second factor.</p>
 */
// Javadoc keeps one line per @param.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects",
        "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Service
public class PrivacyAdminService {

    /** Largest page. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Default page size. */
    private static final int DEFAULT_PAGE_SIZE = 20;

    /**
     * Who is acting.
     *
     * @param id             the admin
     * @param organizationId the organization of the call, null for the platform
     * @param sessionId      the session, for the privacy elevation
     */
    public record Actor(UUID id, UUID organizationId, String sessionId) {

        /** @return whether this is a platform caller */
        public boolean platform() {
            return organizationId == null;
        }
    }

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** Lifecycle. */
    private final DataRequestService lifecycle;

    /** Who may see what. */
    private final DataRequestAccessGuard guard;

    /** Who resolves. */
    private final ResolverPolicy resolvers;

    /** Double confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Response bodies. */
    private final DataRequestViews views;

    /** Execution of approved requests. */
    private final PrivacyExecutionService execution;

    /** Access export. */
    private final AccessExportService exports;

    /** Rectification. */
    private final RectificationService rectifications;

    /**
     * @param repository      stored requests
     * @param lifecycleService lifecycle
     * @param accessGuard     who may see what
     * @param policy          who resolves
     * @param strong          double confirmation
     * @param auditService    audit chains
     * @param viewBuilder     response bodies
     * @param executionService execution of approved requests
     * @param exportService access export
     * @param rectificationService rectification
     */
    public PrivacyAdminService(DataRequestRepository repository, DataRequestService lifecycleService,
                               DataRequestAccessGuard accessGuard, ResolverPolicy policy,
                               PrivacyStrongConfirmation strong, PrivacyAuditService auditService,
                               DataRequestViews viewBuilder, PrivacyExecutionService executionService,
                               AccessExportService exportService, RectificationService rectificationService) {
        this.requests = repository;
        this.lifecycle = lifecycleService;
        this.guard = accessGuard;
        this.resolvers = policy;
        this.confirmation = strong;
        this.audit = auditService;
        this.views = viewBuilder;
        this.execution = executionService;
        this.exports = exportService;
        this.rectifications = rectificationService;
    }

    /**
     * @param actor  the admin
     * @param status one status, or null
     * @param page   zero-based page
     * @param size   page size (capped at 100)
     * @return the inbox page, never including the admin's own requests
     */
    @Transactional(readOnly = true)
    public CollectionPageResponse<DataRequestResponse> inbox(Actor actor, DataRequestStatus status,
                                                             int page, int size) {
        int pageSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        int pageNumber = Math.max(page, 0);
        DataRequestRepository.Filter filter = filter(actor, status);
        long total = requests.count(filter);
        List<DataRequestResponse> content = requests.page(filter, pageSize, pageNumber * pageSize)
                .stream().map(r -> views.of(r, false).withOwn(r.userId().equals(actor.id()))).toList();
        return new CollectionPageResponse<>(content, pageNumber, pageSize, total,
                (int) Math.ceil(total / (double) pageSize));
    }

    /**
     * @param actor the admin
     * @return counts by status and how many are overdue
     */
    @Transactional(readOnly = true)
    public SummaryResponse summary(Actor actor) {
        DataRequestRepository.Filter filter = filter(actor, null);
        Map<String, Long> byStatus = requests.countsByStatus(filter);
        long overdue = requests.page(filter, MAX_PAGE_SIZE * MAX_PAGE_SIZE, 0).stream()
                .filter(r -> r.overdue() && !r.status().isTerminal()).count();
        return new SummaryResponse(byStatus, overdue);
    }

    /**
     * The detail of a request. Always logged as a sensitive read; the identity
     * block is added only with an active privacy elevation.
     *
     * @param actor the admin
     * @param id    the request
     * @return the request, its timeline and, if elevated, the identity
     */
    @Transactional
    public AdminRequestResponse detail(Actor actor, UUID id) {
        DataRequest request = visible(actor, id);
        boolean elevated = confirmation.isElevated(actor.id(), actor.sessionId());
        audit.access(DataRequestService.chainScope(request), "REQUEST_DETAIL_READ", actor.id(),
                request.userId(), request.number());
        IdentityBlock identity = null;
        if (elevated) {
            identity = views.identity(request.userId()).orElse(null);
            audit.access(DataRequestService.chainScope(request), "REQUEST_IDENTITY_READ",
                    actor.id(), request.userId(), request.number());
        }
        return new AdminRequestResponse(views.of(request, true).withOwn(request.userId().equals(actor.id())), identity,
                resolvers.mayResolve(actor.id(), request), elevated);
    }

    /**
     * @param actor        the admin
     * @param id           the request
     * @param confirmed    password and second factor
     * @return the request with its identity verified
     */
    @Transactional
    public DataRequest verifyIdentity(Actor actor, UUID id, Confirmation confirmed) {
        DataRequest request = resolve(actor, id, confirmed);
        return lifecycle.verifyIdentity(request, actor.id(), DataRequestService.ADMIN_VERIFIED);
    }

    /**
     * @param actor        the admin
     * @param id           the request
     * @param justification why the identity is not proven
     * @param confirmed    password and second factor
     * @return the rejected request
     */
    @Transactional
    public DataRequest rejectIdentity(Actor actor, UUID id, String justification,
                                      Confirmation confirmed) {
        DataRequest request = resolve(actor, id, confirmed);
        return lifecycle.rejectIdentity(request, actor.id(), justification);
    }

    /**
     * @param actor     the admin
     * @param id        the request
     * @param confirmed password and second factor
     * @return the request in review
     */
    @Transactional
    public DataRequest startReview(Actor actor, UUID id, Confirmation confirmed) {
        DataRequest request = resolve(actor, id, confirmed);
        return lifecycle.startReview(request, actor.id());
    }

    /**
     * @param actor     the admin
     * @param id        the request
     * @param message   what the person has to provide
     * @param confirmed password and second factor
     */
    @Transactional
    public void requestInformation(Actor actor, UUID id, String message, Confirmation confirmed) {
        DataRequest request = resolve(actor, id, confirmed);
        lifecycle.requestInformation(request, actor.id(), message);
    }

    /**
     * @param actor         the admin
     * @param id            the request
     * @param decision      APPROVE, APPROVE_PARTIAL or REJECT
     * @param norm          legal basis
     * @param justification reason
     * @param keptScope     data keys a partial approval covers
     * @param confirmed     password and second factor
     * @return the decided request
     */
    @Transactional
    public DataRequest decide(Actor actor, UUID id, DataRequestDecision decision, String norm,
                              String justification, String keptScope, Confirmation confirmed) {
        DataRequest request = resolve(actor, id, confirmed);
        return lifecycle.decide(request, actor.id(), decision, norm, justification, keptScope);
    }


    /**
     * Executes an approved erasure. Irreversible: the resolver types the
     * request number in addition to password and second factor.
     *
     * @param actor     the resolver
     * @param id        the request
     * @param confirmed password, second factor and the typed request number
     * @return the request after the execution
     */
    public DataRequest execute(Actor actor, UUID id, Confirmation confirmed) {
        DataRequest request = visible(actor, id);
        if (!resolvers.mayResolve(actor.id(), request)) {
            throw ApiException.accessDenied();
        }
        confirmation.requireResolverTotp(actor.id());
        boolean irreversible = request.type() == DataRequestType.ERASURE;
        confirmation.require(actor.id(), PrivacyScope.key(actor.organizationId()), confirmed,
                irreversible ? request.number() : null);
        return switch (request.type()) {
            case ACCESS -> exports.execute(request, actor.id());
            case RECTIFICATION, UPDATE -> rectifications.execute(request, actor.id());
            default -> execution.execute(request, actor.id());
        };
    }

    /**
     * @param actor the admin
     * @param id    the request
     * @return the request, when the admin may see it (otherwise 404)
     */
    public DataRequest visible(Actor actor, UUID id) {
        return actor.platform() ? guard.forPlatform(actor.id(), id)
                : guard.forOrganization(actor.id(), actor.organizationId(), id);
    }

    /**
     * The checks every resolving action shares: the admin sees the request, may resolve it, has an
     * authenticator app and confirmed with password and second factor.
     *
     * @param actor     the admin
     * @param id        the request
     * @param confirmed password and second factor
     * @return the request
     */
    public DataRequest resolve(Actor actor, UUID id, Confirmation confirmed) {
        DataRequest request = visible(actor, id);
        if (!resolvers.mayResolve(actor.id(), request)) {
            throw ApiException.accessDenied();
        }
        confirmation.requireResolverTotp(actor.id());
        confirmation.require(actor.id(), PrivacyScope.key(actor.organizationId()), confirmed, null);
        return request;
    }

    private DataRequestRepository.Filter filter(Actor actor, DataRequestStatus status) {
        return actor.platform()
                ? new DataRequestRepository.Filter(null,
                        List.of(ResolutionTier.PLATFORM, ResolutionTier.PLATFORM_PEER), status, null,
                        actor.id())
                : new DataRequestRepository.Filter(PrivacyScope.key(actor.organizationId()),
                        List.of(ResolutionTier.ORGANIZATION), status, null, actor.id());
    }
}
