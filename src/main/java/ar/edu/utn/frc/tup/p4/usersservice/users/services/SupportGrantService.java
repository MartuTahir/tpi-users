package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccessChanged;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrantAudit;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrantAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Creates, revokes and uses short-lived organization support grants. */
// Checkstyle requires parameter and return tags, exceeding PMD's Javadoc size cap for these APIs.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
@Service
public class SupportGrantService {

    /** Maximum number of characters in the required audit reason. */
    private static final int MAX_REASON_LENGTH = 1000;
    /** Maximum grant lifetime, as decided for support access. */
    private static final Duration MAX_GRANT_LIFETIME = Duration.ofHours(8);
    /** Smallest usable support-session lifetime. */
    private static final Duration MINIMUM_SESSION_LIFETIME = Duration.ofSeconds(1);

    /** Persistence for support grants. */
    private final SupportGrantRepository grants;
    /** Append-only audit persistence for support grant actions. */
    private final SupportGrantAuditRepository audits;
    /** User rows used to validate platform actors and recipients. */
    private final UserRepository users;
    /** Organization rows used to validate the granted scope. */
    private final OrganizationRepository organizations;
    /** Authentication boundary for scoped support sessions. */
    private final EphemeralTokenService ephemeral;
    /** Permission boundary supplied by the permissions front. */
    private final SupportGrantPermissionChecker permissions;
    /** Publishes transactional permission invalidation events. */
    private final ApplicationEventPublisher accessEvents;

    /**
     * Creates the support-grant application service.
     *
     * @param grantRepository support grant persistence
     * @param auditRepository append-only support audit persistence
     * @param userRepository platform account persistence
     * @param organizationRepository organization persistence
     * @param ephemeralTokenService authentication boundary for support sessions
     * @param permissionChecker permission boundary for support actions
     * @param accessEventPublisher transactional permission invalidation publisher
     */
    public SupportGrantService(SupportGrantRepository grantRepository,
                               SupportGrantAuditRepository auditRepository,
                               UserRepository userRepository,
                               OrganizationRepository organizationRepository,
                               EphemeralTokenService ephemeralTokenService,
                               SupportGrantPermissionChecker permissionChecker,
                               ApplicationEventPublisher accessEventPublisher) {
        this.grants = grantRepository;
        this.audits = auditRepository;
        this.users = userRepository;
        this.organizations = organizationRepository;
        this.ephemeral = ephemeralTokenService;
        this.permissions = permissionChecker;
        this.accessEvents = accessEventPublisher;
    }

    /**
     * Creates a grant for an active platform user and one active organization.
     *
     * @param actorId active platform user creating the grant
     * @param platformUserId active platform user receiving the grant
     * @param organizationId active organization receiving support
     * @param reason required audit reason
     * @param expiresInSeconds requested lifetime, capped at eight hours
     * @return the persisted grant
     */
    @Transactional
    public SupportGrant create(UUID actorId, UUID platformUserId, UUID organizationId,
                               String reason, long expiresInSeconds) {
        User actor = requireActivePlatformUser(actorId);
        permissions.requireManage(actor.getId());
        User target = requireActivePlatformUser(platformUserId);
        Organization organization = requireActiveOrganization(organizationId);
        if (expiresInSeconds < 1 || Duration.ofSeconds(expiresInSeconds).compareTo(MAX_GRANT_LIFETIME) > 0) {
            throw ApiException.validation("La concesión de soporte debe vencer dentro de las ocho horas.");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > MAX_REASON_LENGTH) {
            throw ApiException.validation("El motivo de la concesión de soporte es obligatorio.");
        }
        Instant now = Instant.now();
        SupportGrant grant = SupportGrant.create(target.getId(), organization.getId(), reason,
                actor.getId(), now, now.plusSeconds(expiresInSeconds));
        grants.saveAndFlush(grant);
        audits.save(SupportGrantAudit.record(grant.getId(), organization.getId(), actor.getId(),
                SupportGrantAuditAction.CREATED, now));
        publishPermissionChange(target.getId(), organization.getId(), actor.getId(), "support-grant-created");
        return grant;
    }

    /**
     * Revokes the grant and immediately removes its currently issued Redis session.
     *
     * @param actorId active platform user revoking the grant
     * @param grantId grant identifier
     */
    @Transactional
    public void revoke(UUID actorId, UUID grantId) {
        User actor = requireActivePlatformUser(actorId);
        permissions.requireManage(actor.getId());
        SupportGrant grant = grants.findByIdForUpdate(grantId).orElseThrow(ApiException::routeNotFound);
        UUID supportSessionId = grant.getSupportSessionId();
        if (grant.revoke(actor.getId(), Instant.now())) {
            if (supportSessionId != null) {
                ephemeral.deleteSession(grant.getPlatformUserId(), supportSessionId.toString());
            }
            grants.save(grant);
            audits.save(SupportGrantAudit.record(grant.getId(), grant.getOrganizationId(), actor.getId(),
                    SupportGrantAuditAction.REVOKED, Instant.now()));
            publishPermissionChange(grant.getPlatformUserId(), grant.getOrganizationId(), actor.getId(),
                    "support-grant-revoked");
        }
    }

    /**
     * Issues an access-only support session whose expiry cannot exceed the grant.
     *
     * @param platformUserId active platform user receiving the session
     * @param grantId grant identifier owned by that user
     * @param context trusted client metadata for the session record
     * @return the signed token and its effective lifetime
     */
    @Transactional
    public IssuedSupportSession issueSession(UUID platformUserId, UUID grantId, ClientContext context) {
        return issueSession(platformUserId, grantId, context, null);
    }

    /** Issues support access while replacing the browser's previous SID.
     * @param platformUserId active platform user receiving the session
     * @param grantId grant owned by that user
     * @param context trusted browser metadata
     * @param previousSessionId current validated browser SID, if present
     * @return the signed token and its effective lifetime
     */
    @Transactional
    public IssuedSupportSession issueSession(UUID platformUserId, UUID grantId, ClientContext context,
                                             String previousSessionId) {
        User platformUser = requireActivePlatformUser(platformUserId);
        SupportGrant grant = grants.findByIdAndPlatformUserIdForUpdate(grantId, platformUser.getId())
                .orElseThrow(ApiException::routeNotFound);
        Instant now = Instant.now();
        if (!grant.isActiveAt(now)) {
            deleteSupportSession(grant);
            throw ApiException.routeNotFound();
        }
        Organization organization = organizations.findById(grant.getOrganizationId())
                .filter(item -> item.getStatus() == Organization.Status.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
        permissions.requireUse(platformUser.getId(), organization.getId());

        Duration remaining = Duration.between(now, grant.getExpiresAt());
        if (remaining.isNegative() || remaining.isZero() || remaining.compareTo(MINIMUM_SESSION_LIFETIME) < 0) {
            deleteSupportSession(grant);
            throw ApiException.routeNotFound();
        }

        Duration lifetime = ephemeral.supportSessionLifetime(remaining);
        if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MINIMUM_SESSION_LIFETIME) < 0) {
            deleteSupportSession(grant);
            throw ApiException.routeNotFound();
        }
        UUID previousGrantSession = grant.getSupportSessionId();
        UUID sessionId = UUID.randomUUID();
        String accessToken = ephemeral.issueSupportSession(new EphemeralTokenService.SupportSessionRequest(
                platformUser.getId(), List.of(platformUser.getRole()), platformUser.getAccountStatus(),
                platformUser.mustChangePassword(), platformUser.isFirstLogin(), organization.getId(),
                sessionId, lifetime, context, platformUser.getAuthEpoch()));
        closePreviousSession(platformUser.getId(), previousSessionId, organization.getId());
        if (previousGrantSession != null && !previousGrantSession.equals(sessionId)
                && !previousGrantSession.toString().equals(previousSessionId)) {
            ephemeral.deleteSession(platformUser.getId(), previousGrantSession.toString());
        }
        Instant expiresAt = now.plus(lifetime);
        grant.replaceSession(sessionId, expiresAt);
        audits.save(SupportGrantAudit.record(grant.getId(), organization.getId(), platformUser.getId(),
                SupportGrantAuditAction.USED, now));
        grants.save(grant);
        publishPermissionChange(platformUser.getId(), organization.getId(), platformUser.getId(),
                "support-session-started");

        return new IssuedSupportSession(accessToken, lifetime);
    }

    private void closePreviousSession(UUID platformUserId, String previousSessionId, UUID currentOrganizationId) {
        if (previousSessionId == null || previousSessionId.isBlank()) {
            return;
        }
        ephemeral.revokeSessionAndFamily(platformUserId, previousSessionId);
        UUID previousSupportSession = tryParseSessionId(previousSessionId);
        if (previousSupportSession == null) {
            return;
        }
        grants.findByPlatformUserIdAndSupportSessionIdForUpdate(platformUserId, previousSupportSession)
                .filter(previousGrant -> previousGrant.clearSession(previousSupportSession))
                .ifPresent(previousGrant -> {
                    grants.save(previousGrant);
                    if (!previousGrant.getOrganizationId().equals(currentOrganizationId)) {
                        publishPermissionChange(platformUserId, previousGrant.getOrganizationId(), platformUserId,
                                "support-session-ended");
                    }
                });
    }

    /** Ends the current support browser session and returns the caller to platform login.
     * @param platformUserId validated platform person
     * @param sessionId current support SID
     */
    @Transactional
    public void endSupportSession(UUID platformUserId, String sessionId) {
        User platformUser = requireActivePlatformUser(platformUserId);
        UUID parsedSessionId = parseSessionId(sessionId);
        SupportGrant grant = grants.findByPlatformUserIdAndSupportSessionIdForUpdate(
                        platformUser.getId(), parsedSessionId)
                .orElseThrow(ApiException::routeNotFound);
        if (!grant.clearSession(parsedSessionId)) {
            throw ApiException.routeNotFound();
        }
        grants.save(grant);
        ephemeral.revokeSessionAndFamily(platformUser.getId(), sessionId);
        publishPermissionChange(platformUser.getId(), grant.getOrganizationId(), platformUser.getId(),
                "support-session-ended");
    }

    /** Checks a grant against the exact current browser support session.
     * @param platformUserId actor from the authenticated delegated identity
     * @param organizationId organization from the protected resource
     * @param sessionId SID carried by the validated support access token
     * @return a small current-grant projection
     */
    @Transactional(noRollbackFor = ApiException.class)
    public CurrentGrant currentGrant(UUID platformUserId, UUID organizationId, UUID sessionId) {
        return lookupCurrentGrant(platformUserId, organizationId, sessionId);
    }

    /** Checks a support session identifier from the authenticated gateway principal.
     * @param platformUserId actor from the authenticated delegated identity
     * @param organizationId organization from the protected resource
     * @param sessionIdText SID carried by the validated support access token
     * @return a small current-grant projection
     */
    @Transactional(noRollbackFor = ApiException.class)
    public CurrentGrant currentGrantForSession(UUID platformUserId, UUID organizationId, String sessionIdText) {
        return lookupCurrentGrant(platformUserId, organizationId, tryParseSessionId(sessionIdText));
    }

    private CurrentGrant lookupCurrentGrant(UUID platformUserId, UUID organizationId, UUID sessionId) {
        User user = requireActivePlatformUser(platformUserId);
        Instant now = Instant.now();
        Organization organization = requireActiveOrganization(organizationId);
        List<SupportGrant> grantHistory = grants.findAllByPlatformUserIdAndOrganizationIdForUpdate(
                user.getId(), organization.getId());
        SupportGrant grant = sessionId == null ? null
                : grants.findByPlatformUserIdAndOrganizationIdAndSupportSessionIdForUpdate(
                        user.getId(), organization.getId(), sessionId).orElse(null);
        if (grant == null) {
            recordCheck(grantHistory.stream().findFirst().orElse(null), user.getId(), organization.getId(),
                    SupportGrantAuditAction.DENIED, now);
            throw ApiException.routeNotFound();
        }
        if (!grant.isActiveAt(now) || grant.getSupportSessionUntil() == null
                || !grant.getSupportSessionUntil().isAfter(now)
                || !grant.getExpiresAt().isAfter(now)
                || !withinMaximumLifetime(grant)
                || grant.getSupportSessionUntil().isAfter(grant.getExpiresAt())
                || !organization.getId().equals(grant.getOrganizationId())) {
            recordCheck(grant, user.getId(), organization.getId(), SupportGrantAuditAction.DENIED, now);
            throw ApiException.routeNotFound();
        }
        recordCheck(grant, user.getId(), organization.getId(), SupportGrantAuditAction.CHECKED, now);
        return new CurrentGrant(grant.getId(), user.getId(), organization.getId(), grant.getExpiresAt());
    }

    /** Checks current authority for a consumer that implements the starter's support-grant port.
     * The lookup deliberately has no positive cache and records every decision in Users.
     * @param platformUserId delegated platform actor
     * @param organizationId trusted organization context from the gateway
     * @return the active grant projection
     */
    @Transactional(noRollbackFor = ApiException.class)
    public CurrentGrant currentPermissionGrant(UUID platformUserId, UUID organizationId) {
        User user = requireActivePlatformUser(platformUserId);
        Organization organization = requireActiveOrganization(organizationId);
        Instant now = Instant.now();
        List<SupportGrant> history = grants.findAllByPlatformUserIdAndOrganizationIdForUpdate(
                user.getId(), organization.getId());
        SupportGrant grant = history.stream()
                .filter(candidate -> candidate.isActiveAt(now) && withinMaximumLifetime(candidate))
                .findFirst().orElse(null);
        if (grant == null) {
            recordCheck(history.stream().findFirst().orElse(null), user.getId(), organization.getId(),
                    SupportGrantAuditAction.DENIED, now);
            throw ApiException.routeNotFound();
        }
        recordCheck(grant, user.getId(), organization.getId(), SupportGrantAuditAction.CHECKED, now);
        return new CurrentGrant(grant.getId(), user.getId(), organization.getId(), grant.getExpiresAt());
    }

    private boolean withinMaximumLifetime(SupportGrant grant) {
        Duration lifetime = Duration.between(grant.getCreatedAt(), grant.getExpiresAt());
        return !lifetime.isNegative() && !lifetime.isZero() && lifetime.compareTo(MAX_GRANT_LIFETIME) <= 0;
    }

    private void recordCheck(SupportGrant grant, UUID actorId, UUID organizationId,
                             SupportGrantAuditAction action, Instant now) {
        audits.save(SupportGrantAudit.record(grant == null ? null : grant.getId(), organizationId,
                actorId, action, now));
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // Malformed context deliberately maps to a uniform 404.
    private static UUID parseSessionId(String sessionId) {
        try {
            return UUID.fromString(sessionId);
        } catch (RuntimeException exception) {
            throw ApiException.routeNotFound();
        }
    }

    private static UUID tryParseSessionId(String sessionId) {
        try {
            return UUID.fromString(sessionId);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private User requireActivePlatformUser(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        if (user.getOrganizationId() != null || user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw ApiException.accessDenied();
        }
        return user;
    }

    private Organization requireActiveOrganization(UUID organizationId) {
        return organizations.findById(organizationId)
                .filter(item -> item.getStatus() == Organization.Status.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
    }

    private void deleteSupportSession(SupportGrant grant) {
        if (grant.getSupportSessionId() != null) {
            ephemeral.deleteSession(grant.getPlatformUserId(), grant.getSupportSessionId().toString());
        }
    }

    private void publishPermissionChange(UUID userId, UUID organizationId, UUID actorId, String operation) {
        accessEvents.publishEvent(new AccessChanged(AccessChanged.Scope.USER, userId, null, organizationId,
                actorId, operation, "support-grant"));
    }

    /** Access token and exact TTL for the support session cookie and response.
     *
     * @param accessToken signed access token
     * @param lifetime effective token, cookie and Redis lifetime
     */
    public record IssuedSupportSession(String accessToken, Duration lifetime) { }

    /** Stable O12 lookup result for a current support session.
     * @param grantId persisted concession identifier
     * @param platformUserId platform actor receiving the concession
     * @param organizationId granted organization
     * @param expiresAt concession expiry
     */
    public record CurrentGrant(UUID grantId, UUID platformUserId, UUID organizationId, Instant expiresAt) { }
}
