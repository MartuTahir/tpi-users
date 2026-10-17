package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistEntryAddedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistEntryRemovedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistRequestResolvedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Use cases over the authorized-emails list and the professors' requests to
 * join it.
 */
// One @param per collaborator exceeds PMD's 6-line CommentSize cap below.
// Pagination pushes the existing whitelist/request orchestration over PMD's class-complexity threshold.
// Splitting those established workflows into new layers is outside this pagination change.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
@Service
public class WhitelistService {
    /** Compatibility-constructor lifetime for legacy registration links. */
    private static final long DEFAULT_REGISTRATION_INVITATION_TTL_DAYS = 7;

    /** Roles that can be authorized through the whitelist. */
    private static final Set<Role> WHITELISTABLE_ROLES = EnumSet.of(Role.ADMIN, Role.GESTOR, Role.PROFESSOR);

    /** Maximum whitelist page size accepted from any caller. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Wire name of the role field in an error item. */
    private static final String FIELD_ROLE = "role";

    /** Wire name of the page index in an error item. */
    private static final String FIELD_PAGE = "page";

    /** Wire name of the e-mail field in an error item. */
    private static final String FIELD_EMAIL = "email";

    /** Developer-facing text for a page index beyond the last page. */
    private static final String DETAIL_PAGE_OUT_OF_RANGE = "Requested page is out of range.";

    /** Aggregate type used by invitation mail requests before a user exists. */
    private static final String WHITELIST_AGGREGATE = "whitelist";

    /** Repository of authorized emails. */
    private final EmailWhitelistRepository whitelist;

    /** Repository of the whitelist requests under review. */
    private final WhitelistRequestRepository requests;

    /** User repository, used to find the reviewers and the requester. */
    private final UserRepository users;

    /** Publisher that queues the notification emails. */
    private final NotificationEventPublisher mails;

    /** Publisher of whitelist audit events. */
    private final AccountEventPublisher events;

    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;

    /** Shared deadline policy and expiration transitions. */
    private final WhitelistRequestExpirationService expiration;

    /** Stores the staffNotifications value. */
    private final StaffNotificationPort staffNotifications;

    /** Stores the staffInvitationTokens value. */
    private final StaffInvitationTokenService staffInvitationTokens;

    /** Stores the staffInvitationPolicy value. */
    private final StaffInvitationPolicy staffInvitationPolicy;

    /** Stores the staffInvitationProperties value. */
    private final StaffInvitationProperties staffInvitationProperties;

    /** Stores the institutionalEmailPolicy value. */
    private final InstitutionalEmailPolicy institutionalEmailPolicy;

    /** Public frontend URL used by registration invitation links. */
    private final String frontUrl;

    /**
     * Creates the service with its collaborators.
     *
     * @param whitelistRepository repository of authorized emails
     * @param requestRepository repository of whitelist requests
     * @param userRepository repository of platform users
     * @param mailPublisher publisher that queues notification emails
     * @param eventPublisher publisher of whitelist audit events
     * @param topicProperties Kafka topic properties
     * @param expirationService shared deadline policy and transitions
     * @param frontendUrl public frontend URL used in registration links
     * @param staffNotificationPort outbox port for request and invitation mail
     * @param invitationTokenService persisted invitation token operations
     * @param invitationPolicy actor-to-target role policy
     * @param invitationConfig invitation configuration
     * @param emailPolicy institutional address validation
     */
    @Autowired
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties,
                            WhitelistRequestExpirationService expirationService,
                            StaffNotificationPort staffNotificationPort,
                            StaffInvitationTokenService invitationTokenService,
                            StaffInvitationPolicy invitationPolicy,
                            StaffInvitationProperties invitationConfig,
                            InstitutionalEmailPolicy emailPolicy,
                            @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl) {
        this.whitelist = whitelistRepository;
        this.requests = requestRepository;
        this.users = userRepository;
        this.mails = mailPublisher;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.expiration = expirationService;
        this.staffNotifications = staffNotificationPort;
        this.staffInvitationTokens = invitationTokenService;
        this.staffInvitationPolicy = invitationPolicy;
        this.staffInvitationProperties = invitationConfig;
        this.institutionalEmailPolicy = emailPolicy;
        this.frontUrl = frontendUrl;
    }

    /**
     * Performs the WhitelistService operation.
     * This implementation preserves the contract for subclasses.
     * @param whitelistRepository the whitelistRepository value
     * @param requestRepository the requestRepository value
     * @param userRepository the userRepository value
     * @param mailPublisher the mailPublisher value
     * @param eventPublisher the eventPublisher value
     * @param topicProperties the topicProperties value
     * @param expirationService the expirationService value
     * @param notificationPort the outbox port for staff notifications
     * @param frontendUrl public frontend URL used in invitation links
     */
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties,
                            WhitelistRequestExpirationService expirationService,
                            StaffNotificationPort notificationPort,
                            @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl) {
        this(whitelistRepository, requestRepository, userRepository, mailPublisher, eventPublisher, topicProperties,
                expirationService, notificationPort, null, new StaffInvitationPolicy(),
                new StaffInvitationProperties(), new InstitutionalEmailPolicy(
                        new RegistrationProperties(List.of("frc.utn.edu.ar"),
                                java.time.Duration.ofDays(DEFAULT_REGISTRATION_INVITATION_TTL_DAYS))), frontendUrl);
    }

    /**
     * Performs the WhitelistService operation.
     * This implementation preserves the contract for subclasses.
     * @param whitelistRepository the whitelistRepository value
     * @param requestRepository the requestRepository value
     * @param userRepository the userRepository value
     * @param mailPublisher the mailPublisher value
     * @param eventPublisher the eventPublisher value
     * @param topicProperties the topicProperties value
     * @param expirationService the expirationService value
     * @param frontendUrl the frontendUrl value
     */
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties,
                            WhitelistRequestExpirationService expirationService,
                            String frontendUrl) {
        this(whitelistRepository, requestRepository, userRepository, mailPublisher, eventPublisher,
                topicProperties, expirationService, new StaffNotificationPort() {
                    @Override public void requestSubmitted(UUID requestId, String requestedEmail, String reason) {
                        // This compatibility constructor does not publish mail.
                    }
                    @Override public void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                                                          RequestStatus result, String reason, UUID requesterUserId) {
                        // This compatibility constructor does not publish mail.
                    }
                    @Override public void staffInvitationIssued(UUID invitationId, String email, Role role,
                                                                String firstNames, String rawLink, java.time.Instant expiresAt) {
                        // This compatibility constructor does not publish mail.
                    }
                }, frontendUrl);
    }

    /**
     * Adds an email to the whitelist with the requested role.
     *
     * @param actor the admin performing the change
     * @param email the email to whitelist
     * @param rawRole ADMIN, GESTOR or PROFESSOR, still raw at the boundary
     * @return the id of the created whitelist entry
     */
    @Transactional
    public UUID add(UUID actor, String email, String rawRole) {
        requireAdminOrManager(actor);
        // `rawRole` stays a raw string here, not the enum, for the same reason
        // it stays raw in AddEmailRequest: an invalid enum value at the HTTP
        // boundary would fail Jackson deserialization before Bean Validation
        // runs, producing a generic 400 instead of this explicit message.
        // Parsing it here - not in the controller - enforces the
        // role restriction for every caller, HTTP or not.
        Role effectiveRole = Role.PROFESSOR;
        if (rawRole != null && !rawRole.isBlank()) {
            try {
                effectiveRole = Role.valueOf(rawRole);
            } catch (IllegalArgumentException ignored) {
                throw ApiException.invalidValue("Invalid staff role: '" + ApiException.reflected(rawRole) + "'.", FIELD_ROLE,
                        allowedRoles());
            }
        }
        if (!WHITELISTABLE_ROLES.contains(effectiveRole)) {
            throw ApiException.invalidValue("The whitelist accepts only ADMIN, GESTOR or PROFESSOR.", FIELD_ROLE,
                    allowedRoles());
        }
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        if (!staffInvitationPolicy.canInvite(actorUser.getRole(), effectiveRole,
                staffInvitationProperties.targetEnabled(actorUser.getRole(), effectiveRole))) {
            throw ApiException.accessDenied();
        }
        if (staffInvitationProperties.institutionalEmailRequired(effectiveRole)) {
            institutionalEmailPolicy.validate(email);
        }
        String normalized = email.toLowerCase(Locale.ROOT);
        rejectIfAlreadyRegistered(normalized, effectiveRole);
        if (whitelist.existsByEmailAndDeletedAtIsNull(normalized)) {
            throw ApiException.duplicateEmail();
        }
        EmailWhitelist created = whitelist.saveAndFlush(EmailWhitelist.create(normalized, effectiveRole, actor));

        events.publish(topics.identityAuditEvents(), created.getId().toString(), "WHITELIST_ENTRY_ADDED", 1,
                "whitelist", created.getId(),
                new WhitelistEntryAddedPayload(created.getId().toString(), normalized,
                        effectiveRole.name(), actor.toString()));

        queueRegistrationInvitation(created, actor);

        return created.getId();
    }

    /**
     * Marks the whitelist entry as deleted. Not found also covers an entry
     * that was already removed: {@code deletedAt} is only ever set once, so a
     * second call must not overwrite it or re-publish the event.
     *
     * @param actor the admin performing the removal
     * @param id    the id of the entry to remove
     */
    @Transactional
    public void remove(UUID actor, UUID id) {
        requireAdminOrManager(actor);
        EmailWhitelist e = whitelist.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        if (!staffInvitationPolicy.canInvite(actorUser.getRole(), e.getRole())) {
            throw ApiException.accessDenied();
        }
        if (staffInvitationTokens != null) {
            staffInvitationTokens.revokeByWhitelistEntryId(id);
        }
        e.remove();
        whitelist.save(e);

        events.publish(topics.identityAuditEvents(), id.toString(), "WHITELIST_ENTRY_REMOVED", 1,
                "whitelist", id,
                new WhitelistEntryRemovedPayload(id.toString(), actor.toString()));
    }

    /**
     * Lists a database page of authorized emails with stable newest-first ordering.
     *
     * @param actor the caller requesting the list
     * @param page zero-based page index
     * @param size page size between 1 and 100
     * @return the active entries and pagination metadata
     */
    @Transactional(readOnly = true)
    public WhitelistPageResponse list(UUID actor, int page, int size) {
        requireAdminOrManager(actor);
        if (page < 0) {
            throw ApiException.belowMinimum("Page must be zero or greater.", FIELD_PAGE, 0);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.outOfRange("Page size must be between 1 and 100.", "size", 1, MAX_PAGE_SIZE);
        }
        // JPA offsets are integers; reject oversized offsets with the normal validation contract.
        if ((long) page * size > Integer.MAX_VALUE) {
            throw ApiException.outOfRange(DETAIL_PAGE_OUT_OF_RANGE, FIELD_PAGE, 0, Integer.MAX_VALUE / size);
        }
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<EmailWhitelist> result = actorUser.getRole() == Role.ADMIN
                ? whitelist.findAllByDeletedAtIsNull(pageRequest)
                : whitelist.findAllByRoleInAndDeletedAtIsNull(List.of(Role.GESTOR, Role.PROFESSOR), pageRequest);
        if (page > 0 && page >= result.getTotalPages()) {
            throw ApiException.outOfRange(DETAIL_PAGE_OUT_OF_RANGE, FIELD_PAGE, 0,
                    Math.max(result.getTotalPages() - 1, 0));
        }
        List<WhitelistEntryResponse> content = result.getContent().stream()
                .map(e -> {
                    var invitation = staffInvitationTokens == null ? null : staffInvitationTokens.findLive(e.getId())
                            .map(row -> new WhitelistEntryResponse.InvitationMetadata(row.getId().toString(),
                                    row.getState().name(), row.getExpiresAt())).orElse(null);
                    return new WhitelistEntryResponse(e.getId().toString(), e.getEmail(), e.getRole(),
                            e.getCreatedAt(), invitation);
                })
                .toList();
        return new WhitelistPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * DEC-29 - the ADMIN's review queue, newest first.
     *
     * @param actor the caller requesting the queue
     * @return every whitelist request, newest first
     */
    @Transactional(readOnly = true)
    public List<WhitelistRequestResponse> listRequests(UUID actor) {
        requireAdminOrManager(actor);
        return requests.findAll(Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                .map(r -> new WhitelistRequestResponse(r.getId().toString(), r.getRequestedEmail(),
                        r.getRequestedBy().toString(), r.getStatus(),
                        r.getReason() == null ? "" : r.getReason(),
                        r.getRejectionReason() == null ? "" : r.getRejectionReason(),
                        r.getCreatedAt(), r.getExpiresAt()))
                .toList();
    }

    /**
     * Records a professor's request to add an email to the whitelist.
     *
     * @param professorId the professor making the request
     * @param email the requested email
     * @param reason the reason for the request
     * @return the id of the created request
     */
    @Transactional
    public UUID request(UUID professorId, String email, String reason) {
        requireProfessor(professorId);
        String normalized = email.toLowerCase(Locale.ROOT);
        rejectIfAlreadyRegistered(normalized, Role.PROFESSOR);
        expirePreviousRequest(normalized);
        // The unique key remains the final guard against concurrent submissions.
        WhitelistRequest r = requests.saveAndFlush(
                expiration.newRequest(normalized, professorId, reason));

        // GESTOR now attends the review queue too, so it hears about new
        // requests as well.
        staffNotifications.requestSubmitted(r.getId(), r.getRequestedEmail(), reason);
        return r.getId();
    }

    private void expirePreviousRequest(String email) {
        requests.findPendingIdByEmail(email)
                .flatMap(id -> requests.findByIdForUpdate(UUID.fromString(id)))
                .filter(previous -> previous.getStatus() == RequestStatus.PENDING)
                .ifPresent(previous -> {
                    if (!expiration.expireIfDue(previous)) {
                        throw ApiException.duplicateEmail();
                    }
                    // Free pending_email before Hibernate inserts the replacement.
                    requests.saveAndFlush(previous);
                });
    }

    /**
     * DEC-29 - atomic: approving and adding to the whitelist happen together.
     *
     * @param adminId the admin resolving the request
     * @param requestId the request being resolved
     * @param approve {@code true} to approve, {@code false} to reject
     * @param rejectionReason the reason shown to the requester when rejecting
     */
    @Transactional
    public void resolve(UUID adminId, UUID requestId, boolean approve, String rejectionReason) {
        requireAdminOrManager(adminId);
        // The row lock serializes admins resolving the same request: the second
        // one waits here, then finds it already resolved and gets a 400.
        WhitelistRequest r = requests.findByIdForUpdate(requestId).orElseThrow(ApiException::accessDenied);
        requireResolvable(r, approve, rejectionReason);

        if (approve) {
            approveAndAuthorize(r, adminId);
        } else {
            r.reject(adminId, rejectionReason);
        }
        requests.save(r);

        events.publish(topics.identityAuditEvents(), requestId.toString(), "WHITELIST_REQUEST_RESOLVED", 1,
                "whitelist-request", requestId,
                new WhitelistRequestResolvedPayload(requestId.toString(), r.getRequestedEmail(), approve,
                        adminId.toString()));

        users.findByIdAndDeletedAtIsNull(r.getRequestedBy()).ifPresent(professor ->
                staffNotifications.requestResolved(requestId, r.getRequestedEmail(), professor.getFirstNames(),
                        approve ? RequestStatus.APPROVED : RequestStatus.REJECTED,
                        rejectionReason, professor.getId()));
    }

    private void requireResolvable(WhitelistRequest r, boolean approve, String rejectionReason) {
        if (r.getStatus() == RequestStatus.EXPIRED
                || (r.getStatus() == RequestStatus.PENDING && expiration.isDue(r))) {
            throw ApiException.whitelistRequestExpired();
        }
        if (r.getStatus() != RequestStatus.PENDING) {
            throw ApiException.invalidValue("The request has already been resolved.", "id");
        }
        if (!approve && (rejectionReason == null || rejectionReason.isBlank())) {
            throw ApiException.required("A rejection reason is required.", "rejection_reason");
        }
    }

    private void approveAndAuthorize(WhitelistRequest r, UUID adminId) {
        // A professor request can be filed only before the person finishes signup.
        // If they register on their own while the request is still pending,
        // approving it would not change their role, so the only remaining
        // action is to reject it.
        rejectIfAlreadyRegistered(r.getRequestedEmail(), Role.PROFESSOR);
        // The active_email unique key means an email can
        // only be whitelisted for one role at a time: if it is already
        // active under GESTOR (or another role), approving here would mark
        // the request APPROVED without ever inserting a usable PROFESSOR row.
        boolean alreadyProfessor = whitelist.existsByEmailAndRoleAndDeletedAtIsNull(
                r.getRequestedEmail(), Role.PROFESSOR);
        if (!alreadyProfessor && whitelist.existsByEmailAndDeletedAtIsNull(r.getRequestedEmail())) {
            throw alreadyAuthorizedUnderAnotherRole();
        }
        r.approve(adminId);
        if (!alreadyProfessor) {
            insertProfessorEntry(r.getRequestedEmail(), adminId);
        }
    }

    private void insertProfessorEntry(String email, UUID adminId) {
        EmailWhitelist created;
        try {
            created = whitelist.saveAndFlush(
                    EmailWhitelist.create(email, Role.PROFESSOR, adminId));
        } catch (DataIntegrityViolationException raced) {
            // Another admin whitelisted the same email between the check and the insert.
            throw authorizedInTheMeantime(raced);
        }
        queueRegistrationInvitation(created, adminId);
    }

    /**
     * Stops an invite or a professor request when the address already belongs to a
     * person who already finished signup. A deleted account, and one still waiting
     * on the activation mail, do not count: that address can still be invited.
     * The same role and a different role are different errors so the screen can say
     * which one, and point a role change at user administration.
     *
     * @param normalizedEmail address already stored in lowercase
     * @param requestedRole role the new invite or request is asking for
     */
    private void rejectIfAlreadyRegistered(String normalizedEmail, Role requestedRole) {
        users.findByEmailIn(List.of(normalizedEmail)).stream()
                .filter(user -> user.getDeletedAt() == null)
                .filter(user -> user.getAccountStatus() != AccountStatus.PENDING_EMAIL)
                .max(java.util.Comparator.comparing(User::getCreatedAt))
                .ifPresent(existing -> {
                    if (existing.getRole() == requestedRole) {
                        throw ApiException.alreadyRegistered();
                    }
                    throw ApiException.alreadyRegisteredAsOtherRole(existing.getRole().name());
                });
    }

    private void queueRegistrationInvitation(EmailWhitelist entry, UUID inviterId) {
        if (staffInvitationTokens == null) {
            return;
        }
        User existing = users.findByEmailIn(List.of(entry.getEmail())).stream()
                .filter(user -> user.getDeletedAt() == null)
                .max(java.util.Comparator.comparing(User::getCreatedAt)).orElse(null);
        StaffInvitationTokenService.Issued issued = staffInvitationTokens.issue(entry, inviterId, null,
                existing == null ? null : existing.getId());
        if (existing != null && existing.getAccountStatus() == AccountStatus.ACTIVE) {
            staffInvitationTokens.supersede(issued.invitation());
            return;
        }
        String rawLink = frontUrl + "/staff-invitation#token=" + issued.rawToken();
        staffNotifications.staffInvitationIssued(issued.invitation().getId(), entry.getEmail(), entry.getRole(),
                existing == null ? "" : existing.getFirstNames(), rawLink, issued.invitation().getExpiresAt());
    }

    /**
     * Performs the revokeInvitation operation.
     * This implementation preserves the contract for subclasses.
     * @param actorId the actorId value
     * @param invitationId the invitationId value
     */
    @Transactional
    public void revokeInvitation(UUID actorId, UUID invitationId) {
        if (staffInvitationTokens == null) {
            throw ApiException.invalidInvitation();
        }
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        var invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        if (!staffInvitationPolicy.canInvite(actor.getRole(), invitation.getRole())) {
            throw ApiException.accessDenied();
        }
        staffInvitationTokens.revokeById(invitationId);
    }

    /**
     * Performs the resendInvitation operation.
     * This implementation preserves the contract for subclasses.
     * @param actorId the actorId value
     * @param invitationId the invitationId value
     */
    @Transactional
    public void resendInvitation(UUID actorId, UUID invitationId) {
        if (staffInvitationTokens == null) {
            throw ApiException.invalidInvitation();
        }
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        var invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .orElseThrow(ApiException::invalidInvitation);
        if (!staffInvitationPolicy.canInvite(actor.getRole(), invitation.getRole())) {
            throw ApiException.accessDenied();
        }
        StaffInvitationTokenService.Issued issued = staffInvitationTokens.resendById(invitationId);
        StaffInvitationTokenService.StageRegistration stage = staffInvitationTokens.findRegistration(invitationId)
                .orElse(null);
        staffNotifications.staffInvitationIssued(invitationId, invitation.getEmail(), invitation.getRole(),
                stage == null ? "" : stage.firstNames(), frontUrl + "/staff-invitation#token=" + issued.rawToken(),
                issued.invitation().getExpiresAt());
    }

    private static ApiException authorizedInTheMeantime(DataIntegrityViolationException cause) {
        ApiException failure = ApiException.invalidValue(
                "The email was authorized in the meantime. Reload and try again.", FIELD_EMAIL);
        failure.initCause(cause);
        return failure;
    }

    private static ApiException alreadyAuthorizedUnderAnotherRole() {
        return ApiException.invalidValue(
                "The email is already authorized under another role. Remove it from the whitelist before approving this request.",
                FIELD_EMAIL);
    }

    private static List<String> allowedRoles() {
        return WHITELISTABLE_ROLES.stream().map(Role::name).toList();
    }

    /**
     * Same two-layer defense as {@code UserService}: the ADMIN/GESTOR
     * restriction was until now only an {@code @PreAuthorize} on the
     * controller, so calling this service directly (a future consumer, a
     * test, another entry point) skipped it entirely.
     *
     * @param actorId the id of the caller to check
     */
    private void requireAdminOrManager(UUID actorId) {
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.GESTOR) {
            throw ApiException.accessDenied();
        }
    }

    /**
     * Same two-layer defense as {@link #requireAdminOrManager}: {@code request()}
     * was until now only guarded by the controller's {@code @PreAuthorize},
     * so a future non-HTTP caller inherited no restriction at all.
     *
     * @param actorId the id of the caller to check
     */
    private void requireProfessor(UUID actorId) {
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        if (actor.getRole() != Role.PROFESSOR) {
            throw ApiException.accessDenied();
        }
    }
}
