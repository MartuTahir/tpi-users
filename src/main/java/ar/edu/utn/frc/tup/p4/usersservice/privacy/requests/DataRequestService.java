package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyCrypto;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar.BusinessCalendarStore;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar.DeadlineCalculator;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyNotifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyRateLimiter;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The lifecycle of a data request. Every transition goes through
 * {@link DataRequestStateMachine} and writes, in the same transaction, the
 * request timeline, the audit entry and the events or mails to the person
 * and the task for the resolvers.
 */
// Javadoc keeps one line per @param; the service is the single place of the lifecycle.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.CouplingBetweenObjects", "PMD.PreserveStackTrace",
        "PMD.TooManyFields"})
@Service
public class DataRequestService {

    /** Timeline role of the person. */
    private static final String REQUESTER = "REQUESTER";

    /** Timeline role of a resolver. */
    private static final String RESOLVER = "RESOLVER";

    /** Timeline role of the system. */
    private static final String SYSTEM = "SYSTEM";

    /** Identity proven by re-authentication. */
    public static final String REAUTH = "REAUTH";

    /** Identity verified by an admin. */
    public static final String ADMIN_VERIFIED = "ADMIN_VERIFIED";

    /** Channel: the person filed it from the profile. */
    public static final String CHANNEL_PROFILE = "PROFILE";

    /** Response channel: an administrator delivers the answer through the institutional channel. */
    public static final String OFFICIAL_CHANNEL = "OFFICIAL_CHANNEL";

    /** Channel: staff logged a written request. */
    public static final String CHANNEL_STAFF = "STAFF_WRITTEN";

    /** Task: review a new request. */
    public static final String TASK_REVIEW = "DATA_REQUEST_REVIEW";

    /** Task: review a request of a peer. */
    public static final String TASK_PEER_REVIEW = "PEER_REVIEW";

    /** Task: the approved request waits to be executed. */
    public static final String TASK_EXECUTION = "DATA_REQUEST_EXECUTION";

    /** Task: nobody can resolve. */
    public static final String TASK_RESOLVER_UNAVAILABLE = "RESOLVER_UNAVAILABLE";

    /** Task: tell the external recipients of the data (art. 16.4). */
    public static final String TASK_EXTERNAL_RECIPIENTS = "EXTERNAL_RECIPIENT_NOTICE";

    /** Permission of whoever executes an organization request. */
    private static final String ORG_EXECUTE = "users.data-requests.execute";

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** Who resolves. */
    private final ResolverPolicy resolvers;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Notices to the person. */
    private final PrivacyNotifier notifier;

    /** Tasks for admins. */
    private final PrivacyTaskService tasks;

    /** Five per day. */
    private final PrivacyRateLimiter rateLimiter;

    /** Business calendars. */
    private final BusinessCalendarStore calendars;

    /** Accounts. */
    private final UserRepository users;

    /** Encryption of reasons and contacts. */
    private final PrivacyCrypto crypto;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Clock. */
    private final Clock clock;

    /** Deadline calculator in the organization zone. */
    private final DeadlineCalculator deadlines;

    /**
     * What it takes to file a request.
     *
     * @param subjectId        the person the request is about
     * @param actorId          who files it (the person, or the staff member)
     * @param type             right exercised
     * @param requesterType    on whose behalf
     * @param channel          PROFILE or STAFF_WRITTEN
     * @param declaredReceivedAt when it was received; null means now
     * @param responseChannel  SCREEN, EMAIL or OFFICIAL_CHANNEL
     * @param locale           es, en or pt
     * @param scopeDataKeys    data keys the request is limited to, or null
     * @param reason           the person's reason (kept encrypted), or null
     * @param contact          contact left by someone who cannot sign in (kept encrypted), or null
     */
    public record Create(UUID subjectId, UUID actorId, DataRequestType type,
                         RequesterType requesterType, String channel, Instant declaredReceivedAt,
                         String responseChannel, String locale, String scopeDataKeys,
                         String reason, String contact) { }

    /**
     * @param repository  stored requests
     * @param policy      who resolves
     * @param auditService audit chains
     * @param notice      notices to the person
     * @param taskService tasks for admins
     * @param limiter     five per day
     * @param calendarStore business calendars
     * @param userRepository accounts
     * @param sealer      encryption
     * @param jdbcTemplate JDBC access
     * @param timeSource  clock
     * @param zone        zone in which an organization counts its days
     */
    public DataRequestService(DataRequestRepository repository, ResolverPolicy policy,
                              PrivacyAuditService auditService, PrivacyNotifier notice,
                              PrivacyTaskService taskService, PrivacyRateLimiter limiter,
                              BusinessCalendarStore calendarStore, UserRepository userRepository,
                              PrivacyCrypto sealer, JdbcTemplate jdbcTemplate, Clock timeSource,
                              @Value("${users.privacy.zone:America/Argentina/Cordoba}") String zone) {
        this.requests = repository;
        this.resolvers = policy;
        this.audit = auditService;
        this.notifier = notice;
        this.tasks = taskService;
        this.rateLimiter = limiter;
        this.calendars = calendarStore;
        this.users = userRepository;
        this.crypto = sealer;
        this.jdbc = jdbcTemplate;
        this.clock = timeSource;
        this.deadlines = new DeadlineCalculator(ZoneId.of(zone));
    }

    /**
     * Files a request. A person filing for themselves proved their identity
     * with the strong confirmation, so it starts verified; a request logged
     * by staff starts RECEIVED and an admin verifies it.
     *
     * @param command what is being filed
     * @return the stored request
     */
    @Transactional
    public DataRequest create(Create command) {
        User subject = users.findById(command.subjectId()).orElseThrow(DataRequestService::notFound);
        if (!command.requesterType().mayRequest(command.type())) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_REQUESTER_NOT_ALLOWED,
                    "Requester not allowed", "A successor may only request access.",
                    Map.of("requester_type", command.requesterType().name()));
        }
        rateLimiter.check(subject.getId());
        Instant now = clock.instant();
        Instant received = command.declaredReceivedAt() == null ? now : command.declaredReceivedAt();
        String scopeKey = PrivacyScope.key(subject.getOrganizationId());
        ResolverPolicy.Classification tier = resolvers.classify(subject);
        DeadlineCalculator.Deadline deadline = deadlines.compute(command.type(), received,
                calendars.load(scopeKey));
        boolean selfFiled = CHANNEL_PROFILE.equals(command.channel());
        DataRequest request = new DataRequest(UUID.randomUUID(), number(now), scopeKey,
                subject.getId(), command.type(), DataRequestStatus.RECEIVED, command.locale(),
                command.requesterType(), command.channel(),
                selfFiled ? null : command.actorId(), received, command.responseChannel(),
                tier.tier(), tier.reason(), deadline.dueAt(), deadline.warningAt(), false, null,
                null, null, command.scopeDataKeys(), now);
        try {
            requests.insert(request, now);
        } catch (DuplicateKeyException e) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_ALREADY_OPEN,
                    "Already open", "There is already an open request of this type.",
                    Map.of("type", command.type().name()));
        }
        storeSecrets(request, command);
        String chain = chainScope(request);
        audit.action(chain, "REQUEST_CREATED", command.actorId(), subject.getId(), request.number(),
                "type=" + request.type() + ";tier=" + request.tier(), null);
        audit.timeline(chain, request.id(), "RECEIVED", null, DataRequestStatus.RECEIVED.name(),
                command.actorId(), selfFiled ? REQUESTER : RESOLVER);
        DataRequest stored = request;
        if (selfFiled) {
            stored = verifyIdentity(request, null, REAUTH);
        }
        notifier.notifyPerson(stored, PrivacyEventTypes.REQUEST_RECEIVED, Map.of());
        raiseReviewTask(stored);
        return stored;
    }

    /**
     * Identity verified: by re-authentication or by an admin.
     *
     * @param request  the request (RECEIVED)
     * @param actorId  the admin, or null for re-authentication
     * @param method   REAUTH or ADMIN_VERIFIED
     * @return the request after the transition
     */
    @Transactional
    public DataRequest verifyIdentity(DataRequest request, UUID actorId, String method) {
        DataRequest moved = move(request, DataRequestAction.VERIFY_IDENTITY, actorId,
                "IDENTITY_VERIFIED", actorId == null ? REQUESTER : RESOLVER);
        requests.markIdentityVerified(request.id(), method, actorId, clock.instant());
        audit.action(chainScope(moved), "IDENTITY_VERIFIED", actorId, moved.userId(), moved.number(),
                "method=" + method, null);
        notifier.notifyPerson(moved, PrivacyEventTypes.REQUEST_IDENTITY_VERIFIED, Map.of());
        return moved;
    }

    /**
     * Identity not proven: the request is rejected with the reason.
     *
     * @param request       the request (RECEIVED)
     * @param actorId       the admin
     * @param justification why (kept encrypted)
     * @return the rejected request
     */
    @Transactional
    public DataRequest rejectIdentity(DataRequest request, UUID actorId, String justification) {
        DataRequest moved = move(request, DataRequestAction.REJECT_IDENTITY, actorId,
                "IDENTITY_NOT_PROVEN", RESOLVER);
        audit.action(chainScope(moved), "IDENTITY_REJECTED", actorId, moved.userId(), moved.number(),
                null, justification);
        notifier.notifyPerson(moved, PrivacyEventTypes.REQUEST_REJECTED,
                Map.of("norm", "IDENTITY_NOT_PROVEN", "remedies", remedies()));
        tasks.closeFor(moved.id(), actorId, chainScope(moved));
        return moved;
    }

    /**
     * The resolver opens the request for review.
     *
     * @param request the request (IDENTITY_VERIFIED)
     * @param actorId the resolver
     * @return the request in review
     */
    @Transactional
    public DataRequest startReview(DataRequest request, UUID actorId) {
        DataRequest moved = move(request, DataRequestAction.START_REVIEW, actorId, "IN_REVIEW",
                RESOLVER);
        audit.action(chainScope(moved), "REVIEW_STARTED", actorId, moved.userId(), moved.number(),
                null, null);
        return moved;
    }

    /**
     * Asks the person for a document or a clarification. The legal deadline
     * is not suspended: the state does not change.
     *
     * @param request the request (any open state)
     * @param actorId the resolver
     * @param message what is needed (kept encrypted)
     */
    @Transactional
    public void requestInformation(DataRequest request, UUID actorId, String message) {
        if (request.status().isTerminal()) {
            throw invalidState(request);
        }
        audit.action(chainScope(request), "INFO_REQUESTED", actorId, request.userId(),
                request.number(), null, message);
        audit.timeline(chainScope(request), request.id(), "INFO_REQUESTED", null, null, actorId,
                RESOLVER);
        notifier.notifyPerson(request, PrivacyEventTypes.REQUEST_INFO_REQUESTED, Map.of());
    }

    /**
     * The resolver decides. REJECT closes the request with norm and reason;
     * APPROVE and APPROVE_PARTIAL leave it APPROVED, waiting to be executed.
     *
     * @param request       the request (IN_REVIEW)
     * @param actorId       the resolver
     * @param decision      the decision
     * @param norm          legal basis, required to reject or approve partially
     * @param justification reason (kept encrypted)
     * @param keptScope     data keys a partial approval covers, or null
     * @return the request after the decision
     */
    @Transactional
    public DataRequest decide(DataRequest request, UUID actorId, DataRequestDecision decision,
                              String norm, String justification, String keptScope) {
        boolean needsNorm = decision != DataRequestDecision.APPROVE;
        if (needsNorm && (norm == null || norm.isBlank())) {
            throw ApiException.validation("A rejection or partial approval needs its legal basis.");
        }
        DataRequestStatus next = DataRequestStateMachine.decide(request.status(), decision)
                .orElseThrow(() -> invalidState(request));
        if (!requests.transition(request.id(), request.status(), next, clock.instant())) {
            throw invalidState(request);
        }
        String justificationId = justification == null || justification.isBlank() ? null
                : audit.storeJustification(chainScope(request), justification);
        requests.storeDecision(request.id(), decision, norm, justificationId, keptScope, actorId,
                clock.instant());
        DataRequest decided = requests.find(request.id()).orElseThrow(DataRequestService::notFound);
        String chain = chainScope(decided);
        audit.timeline(chain, decided.id(), "DECIDED_" + decision, request.status().name(),
                next.name(), actorId, RESOLVER);
        audit.action(chain, "DECISION_" + decision, actorId, decided.userId(), decided.number(),
                null, justification);
        tasks.closeFor(decided.id(), actorId, chain);
        if (next == DataRequestStatus.REJECTED) {
            notifier.notifyPerson(decided, PrivacyEventTypes.REQUEST_REJECTED,
                    Map.of("norm", norm, "remedies", remedies()));
        } else {
            notifier.notifyPerson(decided, PrivacyEventTypes.REQUEST_APPROVED,
                    Map.of("partial", decision == DataRequestDecision.APPROVE_PARTIAL));
            tasks.issue(chain, TASK_EXECUTION, decided.id(), decided.number(), decided.tier(),
                    executors(decided), decided.dueAt(), decided.overdue());
            if (reachesExternalRecipients(decided)) {
                tasks.issue(chain, TASK_EXTERNAL_RECIPIENTS, decided.id(), decided.number(), decided.tier(),
                        executors(decided), decided.dueAt(), decided.overdue());
            }
        }
        return decided;
    }

    /**
     * The person desists. Nobody else can cancel a request: an admin rejects.
     *
     * @param request the request
     * @param personId the person desisting (must be the owner)
     * @return the cancelled request
     */
    @Transactional
    public DataRequest desist(DataRequest request, UUID personId) {
        if (!DataRequestStateMachine.actorMayPerform(DataRequestAction.DESIST,
                request.userId().equals(personId))) {
            throw ApiException.accessDenied();
        }
        DataRequest moved = move(request, DataRequestAction.DESIST, personId, "DESISTED", REQUESTER);
        audit.action(chainScope(moved), "REQUEST_CANCELLED", personId, moved.userId(),
                moved.number(), null, null);
        notifier.notifyPerson(moved, PrivacyEventTypes.REQUEST_CANCELLED, Map.of());
        tasks.closeFor(moved.id(), null, chainScope(moved));
        return moved;
    }

    /**
     * Decrypted or plain lookup used by services of this package.
     *
     * @param id request id
     * @return the request, if it exists
     */
    public Optional<DataRequest> find(UUID id) {
        return requests.find(id);
    }

    /**
     * The chain the request is audited in. Requests of organization admins and
     * of platform accounts live in the platform chain, so the other admins of
     * the organization do not learn that a colleague asked (exception to N-31).
     *
     * @param request the request
     * @return organization id, or PLATFORM
     */
    public static String chainScope(DataRequest request) {
        return request.tier() == ResolutionTier.ORGANIZATION ? request.scopeKey()
                : PrivacyScope.PLATFORM;
    }

    /**
     * Opens the review task for the resolvers, or RESOLVER_UNAVAILABLE for the
     * platform when there are none. The tier never changes.
     *
     * @param request the request
     */
    @Transactional
    public void raiseReviewTask(DataRequest request) {
        String chain = chainScope(request);
        List<UUID> recipients = resolvers.resolvers(request);
        String type = request.tier() == ResolutionTier.PLATFORM_PEER ? TASK_PEER_REVIEW : TASK_REVIEW;
        if (tasks.issue(chain, type, request.id(), request.number(), request.tier(), recipients,
                request.dueAt(), request.overdue()) != null) {
            return;
        }
        audit.action(chain, "RESOLVER_UNAVAILABLE", null, null, request.number(),
                "tier=" + request.tier(), null);
        List<UUID> platform = platformResolvers();
        tasks.issue(PrivacyScope.PLATFORM, TASK_RESOLVER_UNAVAILABLE, request.id(), request.number(),
                ResolutionTier.PLATFORM, platform, request.dueAt(), request.overdue());
    }

    /**
     * @param request the request
     * @return the resolvers, for the deadline notices
     */
    public List<UUID> resolversOf(DataRequest request) {
        return resolvers.resolvers(request);
    }

    private List<UUID> platformResolvers() {
        return jdbc.queryForList("SELECT id FROM users WHERE organization_id IS NULL "
                + "AND deleted_at IS NULL AND account_status = 'ACTIVE'", String.class).stream()
                .map(UUID::fromString).filter(id -> resolvers.holdsPlatformResolve(id)).toList();
    }

    /**
     * Erasure and rectification must also be told to the external recipients of the data (art. 16.4).
     *
     * @param request the approved request
     * @return whether the catalog names any external recipient for it
     */
    private boolean reachesExternalRecipients(DataRequest request) {
        if (request.type() != DataRequestType.ERASURE && request.type() != DataRequestType.RECTIFICATION
                && request.type() != DataRequestType.UPDATE) {
            return false;
        }
        Integer external = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_data_catalog WHERE recipients <> "
                + "'NONE'", Integer.class);
        return external != null && external > 0;
    }

    private List<UUID> executors(DataRequest request) {
        return resolvers.resolvers(request).stream()
                .filter(id -> resolvers.holds(id, request.tier() == ResolutionTier.ORGANIZATION
                        ? ORG_EXECUTE : "platform.data-requests.execute")).toList();
    }


    /**
     * Moves a request through the state machine from outside this package
     * (the execution orchestrator), writing the timeline entry.
     *
     * @param request the request
     * @param action  the action
     * @param actorId who acts, or null for the system
     * @param event   timeline event code
     * @return the request after the transition
     */
    @Transactional
    public DataRequest advance(DataRequest request, DataRequestAction action, UUID actorId, String event) {
        return move(request, action, actorId, event, actorId == null ? SYSTEM : RESOLVER);
    }

    /**
     * Closes a confirmed request as INFORMED, except when the person asked for the official channel: then an
     * administrator delivers the answer and registers it, and the request waits in CONFIRMED_BY_ALL.
     *
     * @param confirmed the request (CONFIRMED_BY_ALL)
     * @param actorId   who closes it, or null for the system
     * @param event     timeline event code
     * @return the request after the step
     */
    @Transactional
    public DataRequest informUnlessOfficial(DataRequest confirmed, UUID actorId, String event) {
        if (OFFICIAL_CHANNEL.equals(confirmed.responseChannel())) {
            return confirmed;
        }
        return move(confirmed, DataRequestAction.INFORM, actorId, event, actorId == null ? SYSTEM : RESOLVER);
    }
    private DataRequest move(DataRequest request, DataRequestAction action, UUID actorId,
                             String event, String role) {
        DataRequestStatus next = DataRequestStateMachine.next(request.status(), action)
                .orElseThrow(() -> invalidState(request));
        if (!requests.transition(request.id(), request.status(), next, clock.instant())) {
            throw invalidState(request);
        }
        audit.timeline(chainScope(request), request.id(), event, request.status().name(),
                next.name(), actorId, role);
        if (next.isTerminal() || next == DataRequestStatus.CONFIRMED_BY_ALL) {
            // The data is "under review" (art. 16.6) only while a rectification is open.
            jdbc.update("UPDATE users SET data_under_review_at = NULL WHERE id = ? AND NOT EXISTS "
                    + "(SELECT 1 FROM data_requests r WHERE r.user_id = ? AND r.id <> ? AND r.type IN "
                    + "('RECTIFICATION', 'UPDATE') AND r.status NOT IN ('INFORMED', 'REJECTED', 'FAILED', "
                    + "'CANCELLED', 'CONFIRMED_BY_ALL'))", request.userId().toString(),
                    request.userId().toString(), request.id().toString());
        }
        return requests.find(request.id()).orElseThrow(DataRequestService::notFound);
    }

    private void storeSecrets(DataRequest request, Create command) {
        if (command.reason() != null && !command.reason().isBlank()) {
            String id = audit.storeJustification(chainScope(request), command.reason());
            jdbc.update("UPDATE data_requests SET reason_justification_id = ? WHERE id = ?", id,
                    request.id().toString());
        }
        if (command.contact() != null && !command.contact().isBlank()) {
            PrivacyCrypto.Sealed sealed = crypto.seal(command.contact());
            jdbc.update("INSERT INTO data_request_contacts (data_request_id, contact_enc, nonce, "
                    + "key_version, created_at) VALUES (?, ?, ?, ?, ?)", request.id().toString(),
                    sealed.ciphertext(), sealed.nonce(), PrivacyCrypto.KEY_VERSION,
                    LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        }
    }

    private String number(Instant now) {
        int year = now.atZone(ZoneOffset.UTC).getYear();
        return String.format("DR-%d-%06d", year, requests.nextSequence(year));
    }

    private static List<String> remedies() {
        return List.of("AAIP", "HABEAS_DATA", "LEY_19549");
    }

    private static ApiException notFound() {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                "No such data request.", Map.of());
    }

    private static ApiException invalidState(DataRequest request) {
        return ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE,
                "Invalid state", "The action does not apply in this state.",
                Map.of("status", request.status().name()));
    }

    /**
     * Marks the system as the actor of an automatic step (deadline scan).
     *
     * @return the timeline role of the system
     */
    public static String systemRole() {
        return SYSTEM;
    }
}
