package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * What the platform organization use cases share: the live platform-permission check and the two ways an
 * organization is presented (the platform response and the branding recorded in the audit).
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class PlatformOrganizationSupport {

    /** Live permission calculation used on every request. */
    private final EffectivePermissionService permissions;
    /** Initial administrator invitation, part of the platform response. */
    private final StaffInvitationTokenService invitationTokens;
    /** Resolves the logo address every response exposes. */
    private final OrganizationLogoService logos;

    /**
     * @param effectivePermissionService live actor authorization
     * @param invitationTokenService invitation lookup for the response
     * @param logoService logo address resolution
     */
    public PlatformOrganizationSupport(EffectivePermissionService effectivePermissionService,
                                       StaffInvitationTokenService invitationTokenService,
                                       OrganizationLogoService logoService) {
        this.permissions = effectivePermissionService;
        this.invitationTokens = invitationTokenService;
        this.logos = logoService;
    }

    /**
     * @param actorId the actor
     * @param permission permission code
     * @return whether the actor holds it right now, as an unassigned platform account
     */
    public boolean holds(UUID actorId, String permission) {
        return permissions.snapshot(actorId)
                .filter(snapshot -> snapshot.organizationId() == null)
                .filter(snapshot -> snapshot.permissions().contains(permission))
                .isPresent();
    }

    /**
     * @param actorId the actor
     * @param permission permission code
     */
    public void require(UUID actorId, String permission) {
        if (!holds(actorId, permission)) {
            throw ApiException.accessDenied();
        }
    }

    /**
     * @param organization the organization
     * @return its branding as audited and compared: the logo is the stored external URL or, for an upload,
     *         its object key; never the resolved public path
     */
    public OrganizationBranding brandingOf(Organization organization) {
        return new OrganizationBranding(organization.getStoredDisplayName(),
                organization.getLogoUrl() != null ? organization.getLogoUrl() : organization.getLogoRef(),
                organization.getPrimaryColor());
    }

    /**
     * @param organization the organization
     * @return its platform response with its linked initial administrator invitation, if any
     */
    public PlatformOrganizationResponse view(Organization organization) {
        StaffInvitation invitation = organization.getInitialAdminInvitationId() == null ? null
                : invitationTokens.findById(organization.getInitialAdminInvitationId()).orElse(null);
        return view(organization, invitation);
    }

    /**
     * @param organization the organization
     * @param invitation its invitation, or null
     * @return its platform response
     */
    public PlatformOrganizationResponse view(Organization organization, StaffInvitation invitation) {
        return PlatformOrganizationResponse.from(organization, invitation, logos.url(organization));
    }
}
