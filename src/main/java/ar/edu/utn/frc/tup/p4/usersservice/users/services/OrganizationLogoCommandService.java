package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Platform commands over an organization logo: issue an upload, confirm it and remove it. Every command
 * re-checks {@code platform.organization.write} live and audits the change as a branding change; the storage
 * work is {@link OrganizationLogoService}.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class OrganizationLogoCommandService {

    /** Organization persistence. */
    private final OrganizationRepository organizations;
    /** Append-only branding audit. */
    private final OrganizationAuditRecorder audit;
    /** Logo storage and address resolution. */
    private final OrganizationLogoService logos;
    /** Permission check and organization presentation shared with the other platform use cases. */
    private final PlatformOrganizationSupport support;
    /** Short transaction around the row lock and the reference swap of a confirm. */
    private final TransactionTemplate swap;

    /**
     * @param organizationRepository organization persistence
     * @param auditRecorder platform audit writer
     * @param logoService logo storage and address resolution
     * @param platformSupport permission check and organization presentation
     * @param transactionManager transaction boundary of the reference swap
     */
    public OrganizationLogoCommandService(OrganizationRepository organizationRepository,
                                          OrganizationAuditRecorder auditRecorder,
                                          OrganizationLogoService logoService,
                                          PlatformOrganizationSupport platformSupport,
                                          PlatformTransactionManager transactionManager) {
        this.organizations = organizationRepository;
        this.audit = auditRecorder;
        this.logos = logoService;
        this.support = platformSupport;
        this.swap = new TransactionTemplate(transactionManager);
    }

    /** Issues a presigned upload for an organization logo. It is not tied to an organization, so creation can use it.
     * @param actorId authenticated platform actor
     * @param contentType MIME type of the image to upload
     * @param size size of the image in bytes
     * @return the URL to PUT to, the object key and when the URL expires
     */
    public AvatarUploadResponse requestUpload(UUID actorId, String contentType, long size) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        return logos.requestUpload(actorId, contentType, size);
    }

    /** Makes an uploaded object the organization logo, replacing any previous logo or external URL.
     * @param actorId authenticated platform actor, who must own the pending key
     * @param organizationId organization being changed
     * @param pendingKey key returned by {@link #requestUpload}
     * @return the organization with its new logo
     */
    public PlatformOrganizationResponse confirm(UUID actorId, UUID organizationId, String pendingKey) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        if (!organizations.existsById(organizationId)) {
            throw ApiException.routeNotFound();
        }
        // The slow storage work (head, copy, signature read) runs before the row lock is taken, so a slow
        // storage never blocks branding edits or suspend/reactivate; only the reference swap is locked.
        String promoted = logos.promote(actorId, pendingKey, organizationId);
        try {
            return swap.execute(status -> applyConfirm(actorId, organizationId, pendingKey, promoted));
        } catch (RuntimeException e) {
            logos.discard(promoted);
            throw e;
        }
    }

    private PlatformOrganizationResponse applyConfirm(UUID actorId, UUID organizationId, String pendingKey, String promoted) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        var previous = support.brandingOf(organization);
        String previousRef = organization.getLogoRef();
        organization.changeLogo(promoted);
        organizations.save(organization);
        logos.deleteAfterCommit(previousRef);
        logos.deleteAfterCommit(pendingKey);
        audit.recordBranding(organizationId, actorId, previous, support.brandingOf(organization));
        return support.view(organization);
    }

    /** Removes the logo, uploaded or external. Idempotent: no logo is not an error.
     * @param actorId authenticated platform actor
     * @param organizationId organization being changed
     */
    @Transactional
    public void delete(UUID actorId, UUID organizationId) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        if (organization.getLogoRef() == null && organization.getLogoUrl() == null) {
            return;
        }
        var previous = support.brandingOf(organization);
        String previousRef = organization.getLogoRef();
        organization.clearLogo();
        organizations.save(organization);
        logos.deleteAfterCommit(previousRef);
        audit.recordBranding(organizationId, actorId, previous, support.brandingOf(organization));
    }
}
