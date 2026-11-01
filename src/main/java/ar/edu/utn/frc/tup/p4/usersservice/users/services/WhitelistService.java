package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistEntryAddedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistEntryRemovedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.WhitelistRequestResolvedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.WhitelistQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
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
    private static final int MAX_PAGE_SIZE = QueryPaging.LEGACY_SIZES.maximumSize();

    /** Wire name of the role field in an error item. */
    private static final String FIELD_ROLE = "role";

    /** Wire name of the page index in an error item. */
    private static final String FIELD_PAGE = "page";

    /** Developer-facing text for a page index beyond the last page. */
    private static final String DETAIL_PAGE_OUT_OF_RANGE = "Requested page is out of range.";

    /** Aggregate type used by invitation mail requests before a user exists. */
    private static final String WHITELIST_AGGREGATE = "whitelist";

    /** Repository of authorized emails. */
    private final EmailWhitelistRepository whitelist;

    /** Repository of the whitelist requests under review. */
    private final WhitelistRequestRepository requests;

    /** User repository, used to find active actors and requesters. */
    private final UserRepository users;
    /** Builds organization-specific URLs for staff invitation messages. */
    private final OrganizationRepository organizations;

    /** Loads the active actor used by organization and ownership rules. */
    private final ActiveActorLookup reviewers;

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

    /** Effective permissions of the acting person. */
    private final ActorPermissions permissions;

    /** Public frontend URL used by registration invitation links. */
    private final String frontUrl;

    /**
     * Creates the service with its collaborators.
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
     * @param activeActorLookup loads the active persisted actor
     * @param organizationRepository resolves organization-specific invitation links
     * @param actorPermissions effective permissions of the acting person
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
                            OrganizationRepository organizationRepository,
                            ActorPermissions actorPermissions,
                            ActiveActorLookup activeActorLookup,
                            @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl) {
        this.whitelist = whitelistRepository;
        this.requests = requestRepository;
        this.users = userRepository;
        this.organizations = organizationRepository;
        this.reviewers = activeActorLookup;
        this.mails = mailPublisher;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.expiration = expirationService;
        this.staffNotifications = staffNotificationPort;
        this.staffInvitationTokens = invitationTokenService;
        this.staffInvitationPolicy = invitationPolicy;
        this.staffInvitationProperties = invitationConfig;
        this.institutionalEmailPolicy = emailPolicy;
        this.permissions = actorPermissions;
        this.frontUrl = frontendUrl;
    }

    /**
     * Compatibility constructor for service tests that do not assemble staff links.
     * @param whitelistRepository repository for email whitelist entries.
     * @param requestRepository repository for whitelist requests.
     * @param userRepository repository for user records.
     * @param mailPublisher publisher for notification events.
     * @param eventPublisher publisher for account events.
     * @param topicProperties configured event topics.
     * @param expirationService service that expires pending requests.
     * @param staffNotificationPort the port used to notify staff members.
     * @param invitationTokenService the service that creates and resolves invitation tokens.
     * @param invitationPolicy the policy that controls invitation eligibility.
     * @param invitationConfig the invitation rate and lifetime settings.
     * @param emailPolicy the policy used to validate an email address.
     * @param frontendUrl the frontend base URL used in links.
 * @param actorPermissions effective permissions of the acting person
     */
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
                            ActorPermissions actorPermissions,
                            String frontendUrl) {
        this(whitelistRepository, requestRepository, userRepository, mailPublisher, eventPublisher,
                topicProperties, expirationService, staffNotificationPort, invitationTokenService,
                invitationPolicy, invitationConfig, emailPolicy, null, actorPermissions,
                new ActiveActorLookup(userRepository), frontendUrl);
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
 * @param actorPermissions effective permissions of the acting person
     */
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties,
                            WhitelistRequestExpirationService expirationService,
                            StaffNotificationPort notificationPort,
                            ActorPermissions actorPermissions,
                            @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl) {
        this(whitelistRepository, requestRepository, userRepository, mailPublisher, eventPublisher, topicProperties,
                expirationService, notificationPort, null, new StaffInvitationPolicy(),
                new StaffInvitationProperties(), new InstitutionalEmailPolicy(
                        new InstitutionalDomainsProvider(new RegistrationProperties(List.of("frc.utn.edu.ar"),
                                java.time.Duration.ofDays(DEFAULT_REGISTRATION_INVITATION_TTL_DAYS)))), null, actorPermissions,
                new ActiveActorLookup(userRepository), frontendUrl);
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
 * @param actorPermissions effective permissions of the acting person
     */
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties,
                            WhitelistRequestExpirationService expirationService,
                            ActorPermissions actorPermissions,
                            String frontendUrl) {
        this(whitelistRepository, requestRepository, userRepository, mailPublisher, eventPublisher,
                topicProperties, expirationService, new StaffNotificationPort() {
                    @Override public void requestSubmitted(UUID requestId, UUID organizationId,
                                                          String requestedEmail, String reason) {
                        // This compatibility constructor does not publish mail.
                    }
                    @Override public void requestResolved(UUID requestId, String requestedEmail, String firstNames,
                                                          RequestStatus result, String reason, UUID requesterUserId) {
                        // This compatibility constructor does not publish mail.
                    }
                    @Override public void staffInvitationIssued(UUID invitationId, UUID organizationId,
                                                                String email, Role role,
                                                                String firstNames, String rawLink, java.time.Instant expiresAt) {
                        // This compatibility constructor does not publish mail.
                    }
                }, actorPermissions, frontendUrl);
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
        permissions.require(actor, UsersPermissions.WHITELIST_WRITE);
        User actorUser = requireActor(actor);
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
        requireOrganizationActor(actorUser);
        if (!staffInvitationPolicy.canInvite(inviterLevel(actor), effectiveRole,
                staffInvitationProperties.targetEnabled(inviterLevel(actor), effectiveRole))) {
            throw ApiException.accessDenied();
        }
        String normalized = email.toLowerCase(Locale.ROOT);
        if (actorUser.getOrganizationId() != null) {
            institutionalEmailPolicy.validate(normalized, actorUser.getOrganizationId());
        } else if (staffInvitationProperties.institutionalEmailRequired(effectiveRole)) {
            institutionalEmailPolicy.validate(normalized);
        }
        rejectIfAlreadyRegistered(actorUser.getOrganizationId(), normalized, effectiveRole);
        if (whitelist.existsByOrganizationIdAndEmailAndDeletedAtIsNull(actorUser.getOrganizationId(), normalized)) {
            throw ApiException.duplicateEmail();
        }
        EmailWhitelist created = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                actorUser.getOrganizationId(), normalized, effectiveRole, actor));

        events.publish(topics.identityAuditEvents(), created.getId().toString(), "WHITELIST_ENTRY_ADDED", 1,
                new AccountEventPublisher.EventSource(WHITELIST_AGGREGATE, created.getId(), created.getOrganizationId()),
                new WhitelistEntryAddedPayload(created.getId().toString(), normalized,
                        effectiveRole.name(), actor.toString()));

        queueRegistrationInvitation(created, actor);

        return created.getId();
    }

    /**
     * Issues or recovers the one initial administrator invitation for platform onboarding.
     * The caller must already have checked the platform permission and locked the organization row.
     *
     * @param organizationId organization being provisioned
     * @param platformActorId platform account issuing the invitation
     * @param email first administrator address
     * @return an existing live invitation or the newly issued one
     */
    @Transactional
    StaffInvitation issueInitialOrganizationAdminInvitation(UUID organizationId, UUID platformActorId, String email) {
        if (staffInvitationTokens == null || staffNotifications == null) {
            throw new IllegalStateException("Staff invitation support is unavailable");
        }
        String normalized = email.toLowerCase(Locale.ROOT);
        institutionalEmailPolicy.validate(normalized, organizationId);
        rejectIfAlreadyRegistered(organizationId, normalized, Role.ADMIN);
        if (users.findByOrganizationIdAndEmailIn(null, List.of(normalized)).stream()
                .anyMatch(user -> user.getDeletedAt() == null)
                || whitelist.existsByOrganizationIdAndEmailAndDeletedAtIsNull(null, normalized)) {
            throw ApiException.duplicateEmail();
        }

        EmailWhitelist entry = whitelist.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, normalized)
                .map(existing -> {
                    if (existing.getRole() != Role.ADMIN) {
                        throw ApiException.duplicateEmail();
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    EmailWhitelist created = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                            organizationId, normalized, Role.ADMIN, platformActorId));
                    events.publish(topics.identityAuditEvents(), created.getId().toString(), "WHITELIST_ENTRY_ADDED", 1,
                            new AccountEventPublisher.EventSource(WHITELIST_AGGREGATE, created.getId(), organizationId),
                            new WhitelistEntryAddedPayload(created.getId().toString(), normalized,
                                    Role.ADMIN.name(), platformActorId.toString()));
                    return created;
                });

        staffInvitationTokens.findLive(entry.getId()).ifPresent(existing -> {
            if (!existing.getExpiresAt().isAfter(java.time.Instant.now())) {
                staffInvitationTokens.expireIfPastDeadline(existing.getId());
            } else {
                staffInvitationTokens.revokeById(existing.getId());
            }
        });
        return queueRegistrationInvitation(entry, platformActorId);
    }

    /**
     * Issues the invitation that lets a person register a platform account. The caller must already
     * have checked the platform permissions of the inviter. A live invitation to the same address is
     * replaced, so only the newest link works.
     *
     * @param platformActorId platform account issuing the invitation
     * @param email invited address
     * @return the newly issued invitation
     */
    @Transactional
    StaffInvitation issuePlatformAccountInvitation(UUID platformActorId, String email) {
        if (staffInvitationTokens == null || staffNotifications == null) {
            throw new IllegalStateException("Staff invitation support is unavailable");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (users.findByOrganizationIdAndEmailIn(null, List.of(normalized)).stream()
                .anyMatch(user -> user.getDeletedAt() == null)) {
            throw ApiException.alreadyRegistered();
        }
        EmailWhitelist entry = whitelist.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, normalized)
                .map(existing -> {
                    if (existing.getRole() != Role.ADMIN) {
                        throw ApiException.duplicateEmail();
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    EmailWhitelist created = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                            null, normalized, Role.ADMIN, platformActorId));
                    events.publish(topics.identityAuditEvents(), created.getId().toString(), "WHITELIST_ENTRY_ADDED", 1,
                            new AccountEventPublisher.EventSource(WHITELIST_AGGREGATE, created.getId(), null),
                            new WhitelistEntryAddedPayload(created.getId().toString(), normalized,
                                    Role.ADMIN.name(), platformActorId.toString()));
                    return created;
                });
        staffInvitationTokens.findLive(entry.getId()).ifPresent(existing -> {
            if (existing.getExpiresAt().isAfter(java.time.Instant.now())) {
                staffInvitationTokens.revokeById(existing.getId());
            } else {
                staffInvitationTokens.expireIfPastDeadline(existing.getId());
            }
        });
        return queueRegistrationInvitation(entry, platformActorId);
    }

    /**
     * Revokes a pending platform invitation. The whitelist entry only authorized that invitation, so
     * when nobody is registered under the address the entry is removed too and the address is clean
     * for a later invitation. A person who already registered keeps their entry untouched.
     *
     * @param platformActorId platform account revoking the invitation
     * @param invitationId pending invitation
     */
    @Transactional
    void revokePlatformAccountInvitation(UUID platformActorId, UUID invitationId) {
        if (staffInvitationTokens == null) {
            throw new IllegalStateException("Staff invitation support is unavailable");
        }
        StaffInvitation invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .filter(found -> found.getOrganizationId() == null)
                .orElseThrow(ApiException::routeNotFound);
        staffInvitationTokens.revokeById(invitation.getId());
        boolean registered = users.findByOrganizationIdAndEmailIn(null, List.of(invitation.getEmail())).stream()
                .anyMatch(user -> user.getDeletedAt() == null);
        if (registered) {
            return;
        }
        whitelist.findByIdAndDeletedAtIsNull(invitation.getWhitelistEntryId()).ifPresent(entry -> {
            entry.remove();
            whitelist.save(entry);
            events.publish(topics.identityAuditEvents(), entry.getId().toString(), "WHITELIST_ENTRY_REMOVED", 1,
                    new AccountEventPublisher.EventSource(WHITELIST_AGGREGATE, entry.getId(), null),
                    new WhitelistEntryRemovedPayload(entry.getId().toString(), platformActorId.toString()));
        });
    }

    /**
     * Sends a platform invitation mail again, with a new link, for a pending invitation.
     *
     * @param invitationId pending invitation
     */
    @Transactional
    void resendPlatformAccountInvitation(UUID invitationId) {
        StaffInvitation invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .filter(found -> found.getOrganizationId() == null)
                .orElseThrow(ApiException::routeNotFound);
        StaffInvitationTokenService.Issued issued = staffInvitationTokens.resendById(invitationId);
        staffNotifications.staffInvitationIssued(invitationId, null, invitation.getEmail(), invitation.getRole(),
                "", staffInvitationUrl(null, issued.rawToken()), issued.invitation().getExpiresAt());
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
        permissions.require(actor, UsersPermissions.WHITELIST_WRITE);
        User actorUser = requireActor(actor);
        requireOrganizationActor(actorUser);
        EmailWhitelist e = whitelist.findByIdAndDeletedAtIsNull(id)
                .filter(entry -> Objects.equals(entry.getOrganizationId(), actorUser.getOrganizationId()))
                .orElseThrow(ApiException::routeNotFound);
        if (!staffInvitationPolicy.canInvite(inviterLevel(actor), e.getRole())) {
            throw ApiException.accessDenied();
        }
        if (staffInvitationTokens != null) {
            staffInvitationTokens.revokeByWhitelistEntryId(id);
        }
        e.remove();
        whitelist.save(e);

        events.publish(topics.identityAuditEvents(), id.toString(), "WHITELIST_ENTRY_REMOVED", 1,
                new AccountEventPublisher.EventSource(WHITELIST_AGGREGATE, id, e.getOrganizationId()),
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
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        return list(actor, page, size, actorUser.getOrganizationId());
    }

    /** Lists authorized emails in the trusted organization scope.
     * @param actor authenticated user identifier
     * @param page zero-based page index
     * @param size page size
     * @param organizationId trusted gateway scope
     * @return the active entries and pagination metadata
     */
    @Transactional(readOnly = true)
    public WhitelistPageResponse list(UUID actor, int page, int size, UUID organizationId) {
        permissions.require(actor, UsersPermissions.WHITELIST_READ);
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
        if (actorUser.getOrganizationId() != null
                && !Objects.equals(actorUser.getOrganizationId(), organizationId)) {
            throw ApiException.routeNotFound();
        }
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<EmailWhitelist> result = permissions.managesEveryRole(actor)
                ? whitelist.findAllByOrganizationIdAndDeletedAtIsNull(organizationId, pageRequest)
                : whitelist.findAllByOrganizationIdAndRoleInAndDeletedAtIsNull(
                        organizationId, List.of(Role.GESTOR, Role.PROFESSOR), pageRequest);
        if (page > 0 && page >= result.getTotalPages()) {
            throw ApiException.outOfRange(DETAIL_PAGE_OUT_OF_RANGE, FIELD_PAGE, 0,
                    Math.max(result.getTotalPages() - 1, 0));
        }
        return whitelistPage(result);
    }

    /**
     * Lists a filtered database page under the unchanged reviewer visibility policy.
     * @param actor authenticated actor under existing policy
     * @param parameters bounded filter and page parameters
     * @param organizationId trusted organization scope, or null for platform
     * @return filtered database page
     */
    @Transactional(readOnly = true)
    public WhitelistPageResponse list(UUID actor, MultiValueMap<String, String> parameters, UUID organizationId) {
        permissions.require(actor, UsersPermissions.WHITELIST_READ);
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        if (actorUser.getOrganizationId() != null
                && !Objects.equals(actorUser.getOrganizationId(), organizationId)) {
            throw ApiException.routeNotFound();
        }
        WhitelistQuery query = WhitelistQuery.from(parameters, organizationId, permissions.managesEveryRole(actor));
        Page<EmailWhitelist> result = whitelist.findAll(query.predicate(), query.page());
        QueryPaging.requireInRange(result);
        return whitelistPage(result);
    }

    private WhitelistPageResponse whitelistPage(Page<EmailWhitelist> result) {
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
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        return listRequests(actor, actorUser.getOrganizationId());
    }

    /** Lists whitelist requests in the trusted organization scope.
     * @param actor authenticated user identifier
     * @param organizationId trusted gateway scope
     * @return requests ordered newest first
     */
    @Transactional(readOnly = true)
    public List<WhitelistRequestResponse> listRequests(UUID actor, UUID organizationId) {
        permissions.require(actor, UsersPermissions.WHITELIST_REQUESTS_READ);
        User actorUser = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        if (actorUser.getOrganizationId() != null
                && !Objects.equals(actorUser.getOrganizationId(), organizationId)) {
            throw ApiException.routeNotFound();
        }
        return requests.findAllByOrganizationIdOrderByCreatedAtDesc(organizationId).stream()
                .map(WhitelistRequestResponse::from)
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
        permissions.require(professorId, UsersPermissions.WHITELIST_REQUESTS_WRITE);
        User professor = users.findByIdAndDeletedAtIsNull(professorId).orElseThrow(ApiException::accessDenied);
        requireOrganizationActor(professor);
        UUID organizationId = professor.getOrganizationId();
        String normalized = email.toLowerCase(Locale.ROOT);
        institutionalEmailPolicy.validate(normalized, organizationId);
        rejectIfAlreadyRegistered(organizationId, normalized, Role.PROFESSOR);
        expirePreviousRequest(organizationId, normalized);
        // The unique key remains the final guard against concurrent submissions.
        WhitelistRequest r = requests.saveAndFlush(
                expiration.newRequest(organizationId, normalized, professorId, reason));

        // GESTOR now attends the review queue too, so it hears about new
        // requests as well.
        staffNotifications.requestSubmitted(r.getId(), r.getOrganizationId(), r.getRequestedEmail(), reason);
        return r.getId();
    }

    private void expirePreviousRequest(UUID organizationId, String email) {
        String organizationIdValue = organizationId == null ? null : organizationId.toString();
        requests.findPendingIdByEmail(organizationIdValue, email)
                .flatMap(id -> requests.findByOrganizationIdAndIdForUpdate(organizationId, UUID.fromString(id)))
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
        permissions.require(adminId, UsersPermissions.WHITELIST_REQUESTS_RESOLVE);
        User admin = users.findByIdAndDeletedAtIsNull(adminId).orElseThrow(ApiException::accessDenied);
        requireOrganizationActor(admin);
        // The row lock serializes admins resolving the same request: the second
        // one waits here, then finds it already resolved and gets a 400.
        WhitelistRequest r = requests.findByOrganizationIdAndIdForUpdate(
                admin.getOrganizationId(), requestId).orElseThrow(ApiException::routeNotFound);
        requireResolvable(r, approve, rejectionReason);

        if (approve) {
            approveAndAuthorize(r, adminId);
        } else {
            r.reject(adminId, rejectionReason);
        }
        requests.save(r);

        events.publish(topics.identityAuditEvents(), requestId.toString(), "WHITELIST_REQUEST_RESOLVED", 1,
                new AccountEventPublisher.EventSource("whitelist-request", requestId, r.getOrganizationId()),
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
            throw ApiException.whitelistRequestAlreadyResolved("The request has already been resolved.");
        }
        if (!approve && (rejectionReason == null || rejectionReason.isBlank())) {
            throw ApiException.required("A rejection reason is required.", "rejection_reason");
        }
    }

    private void approveAndAuthorize(WhitelistRequest r, UUID adminId) {
        institutionalEmailPolicy.validate(r.getRequestedEmail(), r.getOrganizationId());
        // A professor request can be filed only before the person finishes signup.
        // If they register on their own while the request is still pending,
        // approving it would not change their role, so the only remaining
        // action is to reject it.
        rejectIfAlreadyRegistered(r.getOrganizationId(), r.getRequestedEmail(), Role.PROFESSOR);
        // The active_email unique key means an email can
        // only be whitelisted for one role at a time: if it is already
        // active under GESTOR (or another role), approving here would mark
        // the request APPROVED without ever inserting a usable PROFESSOR row.
        boolean alreadyProfessor = whitelist.existsByOrganizationIdAndEmailAndRoleAndDeletedAtIsNull(r.getOrganizationId(),
                r.getRequestedEmail(), Role.PROFESSOR);
        if (!alreadyProfessor && whitelist.existsByOrganizationIdAndEmailAndDeletedAtIsNull(
                r.getOrganizationId(), r.getRequestedEmail())) {
            throw alreadyAuthorizedUnderAnotherRole();
        }
        r.approve(adminId);
        if (!alreadyProfessor) {
            insertProfessorEntry(r.getOrganizationId(), r.getRequestedEmail(), adminId);
        }
    }

    private void insertProfessorEntry(UUID organizationId, String email, UUID adminId) {
        EmailWhitelist created;
        try {
            created = whitelist.saveAndFlush(
                    EmailWhitelist.createForOrganization(organizationId, email, Role.PROFESSOR, adminId));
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
 * @param organizationId the organization identifier that scopes the operation.
 */
    private void rejectIfAlreadyRegistered(UUID organizationId, String normalizedEmail, Role requestedRole) {
        users.findByOrganizationIdAndEmailIn(organizationId, List.of(normalizedEmail)).stream()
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

    private StaffInvitation queueRegistrationInvitation(EmailWhitelist entry, UUID inviterId) {
        if (staffInvitationTokens == null) {
            return null;
        }
        User existing = users.findByOrganizationIdAndEmailIn(entry.getOrganizationId(), List.of(entry.getEmail())).stream()
                .filter(user -> user.getDeletedAt() == null)
                .max(java.util.Comparator.comparing(User::getCreatedAt)).orElse(null);
        StaffInvitationTokenService.Issued issued = staffInvitationTokens.issue(entry, inviterId, null,
                existing == null ? null : existing.getId());
        if (existing != null && existing.getAccountStatus() == AccountStatus.ACTIVE) {
            staffInvitationTokens.supersede(issued.invitation());
            return issued.invitation();
        }
        String rawLink = staffInvitationUrl(entry.getOrganizationId(), issued.rawToken());
        staffNotifications.staffInvitationIssued(issued.invitation().getId(), entry.getOrganizationId(),
                entry.getEmail(), entry.getRole(),
                existing == null ? "" : existing.getFirstNames(), rawLink, issued.invitation().getExpiresAt());
        return issued.invitation();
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
        permissions.require(actorId, UsersPermissions.STAFF_INVITATIONS_WRITE);
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        requireOrganizationActor(actor);
        var invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .orElseThrow(ApiException::routeNotFound);
        if (!Objects.equals(actor.getOrganizationId(), invitation.getOrganizationId())) {
            throw ApiException.routeNotFound();
        }
        if (!staffInvitationPolicy.canInvite(inviterLevel(actorId), invitation.getRole())) {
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
        permissions.require(actorId, UsersPermissions.STAFF_INVITATIONS_WRITE);
        User actor = users.findByIdAndDeletedAtIsNull(actorId).orElseThrow(ApiException::accessDenied);
        requireOrganizationActor(actor);
        var invitation = staffInvitationTokens.findInvitationForUpdate(invitationId)
                .orElseThrow(ApiException::routeNotFound);
        if (!Objects.equals(actor.getOrganizationId(), invitation.getOrganizationId())) {
            throw ApiException.routeNotFound();
        }
        if (!staffInvitationPolicy.canInvite(inviterLevel(actorId), invitation.getRole())) {
            throw ApiException.accessDenied();
        }
        StaffInvitationTokenService.Issued issued = staffInvitationTokens.resendById(invitationId);
        StaffInvitationTokenService.StageRegistration stage = staffInvitationTokens.findRegistration(invitationId)
                .orElse(null);
        staffNotifications.staffInvitationIssued(invitationId, invitation.getOrganizationId(),
                invitation.getEmail(), invitation.getRole(),
                stage == null ? "" : stage.firstNames(),
                staffInvitationUrl(invitation.getOrganizationId(), issued.rawToken()),
                issued.invitation().getExpiresAt());
    }

    private String staffInvitationUrl(UUID organizationId, String token) {
        String entryPath;
        if (organizationId == null) {
            entryPath = "/platform";
        } else {
            entryPath = organizations.findById(organizationId)
                    .map(organization -> "/o/" + organization.getSlug())
                    .orElseThrow(() -> new IllegalStateException("Invitation organization no longer exists"));
        }
        return frontUrl + entryPath + "/staff-invitation#token=" + token;
    }

    private static ApiException authorizedInTheMeantime(DataIntegrityViolationException cause) {
        ApiException failure = ApiException.emailAlreadyWhitelisted(
                "The email was authorized in the meantime. Reload and try again.");
        failure.initCause(cause);
        return failure;
    }

    private static ApiException alreadyAuthorizedUnderAnotherRole() {
        return ApiException.emailWhitelistedUnderOtherRole(
                "The email is already authorized under another role. Remove it from the whitelist before approving this request.");
    }

    // The most senior role the actor may invite is read from permissions, never from the role label.
    private Role inviterLevel(UUID actorId) {
        return permissions.managesEveryRole(actorId) ? Role.ADMIN : Role.GESTOR;
    }

    private static List<String> allowedRoles() {
        return WHITELISTABLE_ROLES.stream().map(Role::name).toList();
    }

    /**
     * Loads the persisted actor after the permission check at the service boundary.
     * @param actorId the id of the caller to check
     * @return the active persisted user
     */
    private User requireActor(UUID actorId) {
        return reviewers.requireActiveActor(actorId);
    }

    private static void requireOrganizationActor(User actor) {
        if (actor.getOrganizationId() == null) {
            throw ApiException.accessDenied();
        }
    }
}
