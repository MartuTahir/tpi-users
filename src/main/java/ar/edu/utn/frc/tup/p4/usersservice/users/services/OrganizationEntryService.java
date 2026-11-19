package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.config.GoogleProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Resolves public organization entry context without revealing account data. */
@Service
@SuppressWarnings("PMD.CommentSize") // Public context fields each need an API description.
public class OrganizationEntryService {

    /** Repository used to load active organization records. */
    private final OrganizationRepository organizations;

    /** Google sign-in capability, enabled only when a client id is configured. */
    private final GoogleProperties google;

    /** Resolves the logo address: the uploaded logo public path or the external URL. */
    private final OrganizationLogoUrls logoUrls;

    /** Creates the public organization context resolver.
     *
     * @param organizationRepository repository used to load organizations
     * @param googleProperties Google sign-in configuration
     * @param organizationLogoUrls logo address resolution
     */
    public OrganizationEntryService(OrganizationRepository organizationRepository, GoogleProperties googleProperties,
                                    OrganizationLogoUrls organizationLogoUrls) {
        this.organizations = organizationRepository;
        this.google = googleProperties;
        this.logoUrls = organizationLogoUrls;
    }

    /**
     * Returns only active organizations; unknown and suspended slugs share one 404.
     * @param slug the organization slug
     * @return the active organization selected by the slug
     */
    @Transactional(readOnly = true)
    public Organization requireActive(String slug) {
        if (slug == null || slug.isBlank()) {
            throw ApiException.routeNotFound();
        }
        return organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
    }

    /**
     * Public branding and entry policy used before the browser starts login.
     * @param slug the organization slug
     * @return public branding and authentication methods for the organization
     */
    @Transactional(readOnly = true)
    public OrganizationPublicResponse publicContext(String slug) {
        Organization organization = requireActive(slug);
        return new OrganizationPublicResponse(
                organization.getSlug(), organization.getName(), organization.getDisplayName(), logoUrls.url(organization),
                organization.getPrimaryColor(), accessMethods(), false, organization.signInMascot());
    }

    private List<String> accessMethods() {
        return google.configured() ? List.of("password", "google") : List.of("password");
    }

    /** Public branding and available entry options returned to a browser.
     *
     * @param slug public organization slug
     * @param name organization name
     * @param displayName name shown on login, sidebar and topbar; equals name when none was set
     * @param logoUrl optional organization logo URL
     * @param primaryColor optional organization brand color
     * @param accessMethods authentication methods enabled for this entry page
     * @param selfRegistration whether public self-registration is enabled
     * @param signInMascot mascot shown on sign-in and registration; {@code NONE} when off
     */
    public record OrganizationPublicResponse(String slug, String name,
                                             @com.fasterxml.jackson.annotation.JsonProperty("display_name") String displayName,
                                             @com.fasterxml.jackson.annotation.JsonProperty("logo_url") String logoUrl,
                                             @com.fasterxml.jackson.annotation.JsonProperty("primary_color") String primaryColor,
                                             @com.fasterxml.jackson.annotation.JsonProperty("access_methods") List<String> accessMethods,
                                              @com.fasterxml.jackson.annotation.JsonProperty("self_registration")
                                              boolean selfRegistration,
                                              @com.fasterxml.jackson.annotation.JsonProperty("sign_in_mascot")
                                              Mascot signInMascot) { }
}
