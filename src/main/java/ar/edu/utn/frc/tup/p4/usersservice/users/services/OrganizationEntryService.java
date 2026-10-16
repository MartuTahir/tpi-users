package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Resolves public organization entry context without revealing account data. */
@Service
@SuppressWarnings("PMD.CommentSize") // Public context fields each need an API description.
public class OrganizationEntryService {

    /** Methods shown on the public organization entry page. */
    private static final List<String> ACCESS_METHODS = List.of("password", "google", "github");

    /** Repository used to load active organization records. */
    private final OrganizationRepository organizations;

    /** Creates the public organization context resolver.
     *
     * @param organizationRepository repository used to load organizations
     */
    public OrganizationEntryService(OrganizationRepository organizationRepository) {
        this.organizations = organizationRepository;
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
                organization.getSlug(), organization.getName(), organization.getLogoUrl(),
                organization.getPrimaryColor(), ACCESS_METHODS, false);
    }

    /** Public branding and available entry options returned to a browser.
     *
     * @param slug public organization slug
     * @param name organization display name
     * @param logoUrl optional organization logo URL
     * @param primaryColor optional organization brand color
     * @param accessMethods authentication methods enabled for this entry page
     * @param selfRegistration whether public self-registration is enabled
     */
    public record OrganizationPublicResponse(String slug, String name,
                                             @com.fasterxml.jackson.annotation.JsonProperty("logo_url") String logoUrl,
                                             @com.fasterxml.jackson.annotation.JsonProperty("primary_color") String primaryColor,
                                             @com.fasterxml.jackson.annotation.JsonProperty("access_methods") List<String> accessMethods,
                                              @com.fasterxml.jackson.annotation.JsonProperty("self_registration")
                                              boolean selfRegistration) { }
}
