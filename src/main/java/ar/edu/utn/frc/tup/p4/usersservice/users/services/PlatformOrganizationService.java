package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OrganizationEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBrandingRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AllowedEmailDomainsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationManagementAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/** Platform use cases for creating, listing and changing organization lifecycle state. */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.ParameterNumber", "PMD.GodClass"})
public class PlatformOrganizationService {

    /** Fixed seed organization that cannot receive a platform onboarding invitation. */
    private static final UUID TUP_ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    /** Highest permitted number of organizations in one page. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Organizations and their onboarding marker. */
    private final OrganizationRepository organizations;
    /** Existing lifecycle operations, including Redis state and session revocation. */
    private final OrganizationLifecycleService lifecycle;
    /** Existing invitation and whitelist flow. */
    private final WhitelistService whitelist;
    /** Invitation lifecycle and expiry handling. */
    private final StaffInvitationTokenService invitationTokens;
    /** Append-only operation audit and outbox publisher. */
    private final OrganizationAuditRecorder audit;
    /** Logo promotion and cleanup, and the logo address every response exposes. */
    private final OrganizationLogoService logos;
    /** Permission check and organization presentation shared with the logo commands. */
    private final PlatformOrganizationSupport support;

    /**
     * Creates platform organization use cases.
     *
     * @param organizationRepository organization persistence
     * @param lifecycleService existing lifecycle operations
     * @param whitelistService existing staff invitation flow
     * @param invitationTokenService invitation state management
     * @param auditRecorder platform audit and event writer
     * @param logoService logo promotion and cleanup
     * @param platformSupport permission check and organization presentation
     */
    public PlatformOrganizationService(OrganizationRepository organizationRepository,
                                       OrganizationLifecycleService lifecycleService,
                                       WhitelistService whitelistService,
                                       StaffInvitationTokenService invitationTokenService,
                                       OrganizationAuditRecorder auditRecorder,
                                       OrganizationLogoService logoService,
                                       PlatformOrganizationSupport platformSupport) {
        this.organizations = organizationRepository;
        this.lifecycle = lifecycleService;
        this.whitelist = whitelistService;
        this.invitationTokens = invitationTokenService;
        this.audit = auditRecorder;
        this.logos = logoService;
        this.support = platformSupport;
    }

    /** Creates an organization and its exclusive first administrator invitation, or recovers that workflow.
     * @param actorId authenticated platform actor
     * @param request validated organization and first administrator details
     * @return persisted response and whether the organization row was newly created
     */
    @Transactional
    public ProvisioningResult create(UUID actorId, PlatformOrganizationCreateRequest request) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        requireOneLogoSource(request);
        String slug = request.slug();
        List<String> requestedDomains = ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains
                .normalize(request.allowedEmailDomains());
        Organization organization = organizations.findBySlugForUpdate(slug).orElse(null);
        boolean created = organization == null;
        if (created) {
            organization = lifecycle.create(slug, request.name());
            organization.replaceAllowedEmailDomains(new LinkedHashSet<>(requestedDomains));
            organization.updateBranding(request.displayName(), request.logoUrl(), request.primaryColor());
            organizations.saveAndFlush(organization);
            promoteLogo(actorId, organization, request.logoKey());
        } else if (!organization.getName().equals(request.name())) {
            throw ApiException.conflict("The organization slug is already assigned to another name.");
        } else if (!brandingMatches(organization, request)) {
            throw ApiException.conflict("The requested branding differs from the existing organization.");
        } else if (!organization.getAllowedEmailDomains().equals(requestedDomains)) {
            throw ApiException.conflict("The requested email-domain policy differs from the existing organization.");
        }
        if (TUP_ORGANIZATION_ID.equals(organization.getId())) {
            throw ApiException.conflict("The seeded TUP organization cannot use platform first-administrator provisioning.");
        }

        boolean firstProvisioning = organization.getInitialAdminInvitationId() == null;
        String email = request.initialAdminEmail().trim().toLowerCase(java.util.Locale.ROOT);
        StaffInvitation linked = existingInvitation(organization, email);
        if (linked != null) {
            if (created) {
                audit.record(organization.getId(), actorId, OrganizationManagementAuditEntry.Action.ORGANIZATION_CREATED,
                        null);
                audit.publishCreated(organization);
            }
            return new ProvisioningResult(support.view(organization, linked), created);
        }
        if (lifecycle.hasQualifyingAdministrator(organization.getId())) {
            throw ApiException.conflict("The organization already has an active ORG_ADMIN.");
        }

        StaffInvitation invitation = whitelist.issueInitialOrganizationAdminInvitation(
                organization.getId(), actorId, email);
        organization.setInitialAdminInvitation(invitation.getId());
        organizations.save(organization);
        if (created || firstProvisioning) {
            audit.record(organization.getId(), actorId, OrganizationManagementAuditEntry.Action.ORGANIZATION_CREATED,
                    null);
        }
        if (created || firstProvisioning) {
            audit.publishCreated(organization);
        }
        audit.record(organization.getId(), actorId,
                OrganizationManagementAuditEntry.Action.INITIAL_ADMIN_INVITED, invitation.getEmail());
        return new ProvisioningResult(support.view(organization, invitation), created);
    }

    /** Lists organizations for an authorized platform reader.
     * @param actorId authenticated platform actor
     * @param page zero-based page index
     * @param size number of entries to return
     * @return a stable page ordered newest first
     */
    @Transactional(readOnly = true)
    public PlatformOrganizationPageResponse list(UUID actorId, int page, int size) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        validatePage(page, size);
        Page<Organization> result = organizations.findAll(PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("slug"))));
        return new PlatformOrganizationPageResponse(result.getContent().stream()
                .map(organization -> support.view(organization, null))
                        .toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    /** Reads one organization and its initial invitation metadata.
     * @param actorId authenticated platform actor
     * @param organizationId requested organization
     * @return organization details
     */
    @Transactional(readOnly = true)
    public PlatformOrganizationResponse get(UUID actorId, UUID organizationId) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        Organization organization = organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound);
        return support.view(organization);
    }

    /** Replaces the email-domain list while preserving a pending first-admin invitation.
     * @param actorId authenticated platform actor
     * @param organizationId organization being changed
     * @param request complete replacement list
     */
    @Transactional
    public void replaceAllowedEmailDomains(UUID actorId, UUID organizationId, AllowedEmailDomainsRequest request) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        List<String> nextDomains = ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains
                .normalize(request.allowedEmailDomains());
        UUID invitationId = organization.getInitialAdminInvitationId();
        if (invitationId != null) {
            invitationTokens.findById(invitationId).filter(StaffInvitation::isLive).ifPresent(invitation -> {
                String emailDomain = ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains
                        .fromEmail(invitation.getEmail());
                if (!nextDomains.isEmpty() && !nextDomains.contains(emailDomain)) {
                    throw ApiException.permissionConflict();
                }
            });
        }
        List<String> previousDomains = organization.getAllowedEmailDomains();
        if (previousDomains.equals(nextDomains)) {
            return;
        }
        organization.replaceAllowedEmailDomains(new LinkedHashSet<>(nextDomains));
        organizations.save(organization);
        audit.recordEmailDomains(organizationId, actorId, previousDomains, nextDomains);
    }

    /** Replaces display name and color (absent values are cleared) and, when it carries one, the external logo URL;
     * an absent logo URL leaves the logo alone. An unchanged request is a no-op.
     * @param actorId authenticated platform actor
     * @param organizationId organization being changed
     * @param request branding replacement
     * @return the organization with its new branding
     */
    @Transactional
    public PlatformOrganizationResponse replaceBranding(UUID actorId, UUID organizationId,
                                                        OrganizationBrandingRequest request) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        OrganizationBranding previous = support.brandingOf(organization);
        String previousRef = organization.getLogoRef();
        boolean sendsLogo = request.logoUrl() != null;
        OrganizationBranding next = new OrganizationBranding(request.displayName(),
                sendsLogo ? request.logoUrl() : previous.logoUrl(), request.primaryColor());
        if (!previous.equals(next)) {
            organization.updateBranding(next.displayName(), sendsLogo ? request.logoUrl() : organization.getLogoUrl(),
                    next.primaryColor());
            organizations.save(organization);
            if (sendsLogo) {
                logos.deleteAfterCommit(previousRef);
            }
            audit.recordBranding(organizationId, actorId, previous, next);
        }
        return support.view(organization);
    }

    private static void requireOneLogoSource(PlatformOrganizationCreateRequest request) {
        if (request.logoKey() != null && request.logoUrl() != null) {
            throw ApiException.validation("Send either logo_url or logo_key, not both.");
        }
    }

    // Promoted inside the creating transaction: a rollback deletes the copy (see OrganizationLogoService).
    private void promoteLogo(UUID actorId, Organization organization, String logoKey) {
        if (logoKey != null) {
            organization.changeLogo(logos.promote(actorId, logoKey, organization.getId()));
        }
    }

    private static boolean brandingMatches(Organization organization, PlatformOrganizationCreateRequest request) {
        return java.util.Objects.equals(request.displayName(), organization.getStoredDisplayName())
                && java.util.Objects.equals(request.logoUrl(), organization.getLogoUrl())
                && java.util.Objects.equals(request.primaryColor(), organization.getPrimaryColor());
    }

    /** Suspends one organization when the actor has the dedicated lifecycle permission.
     * @param actorId authenticated platform actor
     * @param organizationId requested organization
     */
    @Transactional
    public void suspend(UUID actorId, UUID organizationId) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_SUSPEND);
        if (lifecycle.suspend(organizationId)) {
            audit.record(organizationId, actorId, OrganizationManagementAuditEntry.Action.SUSPENDED, null);
            audit.publishStatus(organizationId, Organization.Status.SUSPENDED,
                    OrganizationEventType.ORGANIZATION_SUSPENDED);
        }
    }

    /** Reactivates one organization; previous browser sessions stay revoked.
     * @param actorId authenticated platform actor
     * @param organizationId requested organization
     */
    @Transactional
    public void reactivate(UUID actorId, UUID organizationId) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_SUSPEND);
        if (lifecycle.reactivate(organizationId)) {
            audit.record(organizationId, actorId, OrganizationManagementAuditEntry.Action.REACTIVATED, null);
            audit.publishStatus(organizationId, Organization.Status.ACTIVE,
                    OrganizationEventType.ORGANIZATION_REACTIVATED);
        }
    }

    private StaffInvitation existingInvitation(Organization organization, String email) {
        UUID invitationId = organization.getInitialAdminInvitationId();
        if (invitationId == null) {
            return null;
        }
        StaffInvitation invitation = invitationTokens.findById(invitationId).orElseThrow(() ->
                ApiException.conflict("The organization onboarding marker refers to a missing invitation."));
        if (!email.equals(invitation.getEmail())) {
            throw ApiException.conflict("The requested first administrator differs from the existing invitation.");
        }
        if (invitation.getState() == StaffInvitationState.VERIFIED) {
            return invitation;
        }
        if (invitation.isLive() && invitation.getExpiresAt().isAfter(Instant.now())) {
            boolean inviterStillAuthorized = support.holds(invitation.getInviterId(),
                    UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
            if (inviterStillAuthorized) {
                return invitation;
            }
            invitationTokens.revokeById(invitation.getId());
            return null;
        }
        if (invitation.isLive()) {
            invitationTokens.expireIfPastDeadline(invitation.getId());
        }
        return null;
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.validation("La página debe ser >= 0 y el tamaño debe estar entre 1 y 100.");
        }
    }

    /** Organization response and creation flag used by the controller status code.
     * @param organization safe API representation
     * @param created whether the organization row was newly created
     */
    public record ProvisioningResult(PlatformOrganizationResponse organization, boolean created) { }
}
