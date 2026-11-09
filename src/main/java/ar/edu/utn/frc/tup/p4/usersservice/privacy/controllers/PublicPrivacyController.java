package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.PublicTermsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.PrivacyProfileService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The retention terms an institution applies and its data contact, public and
 * without a session: the terms and conditions point here, and the footer of
 * the front links to the contact (the ARCO channel).
 */
@RestController
@RequestMapping("${app.api.public-path}/organizations")
@Tag(name = "Privacy: public")
public class PublicPrivacyController {

    /** Organizations. */
    private final OrganizationRepository organizations;

    /** Retention terms. */
    private final RetentionTemplateService templates;

    /** Privacy profile. */
    private final PrivacyProfileService profiles;

    /**
     * @param organizationRepository organizations
     * @param templateService        retention terms
     * @param profileService         privacy profile
     */
    public PublicPrivacyController(OrganizationRepository organizationRepository,
                                   RetentionTemplateService templateService,
                                   PrivacyProfileService profileService) {
        this.organizations = organizationRepository;
        this.templates = templateService;
        this.profiles = profileService;
    }

    /**
     * @param slug public slug of the institution
     * @return the terms in force, the responsible party and the data contact
     */
    @GetMapping("/{slug}/retention-terms")
    @Operation(summary = "Published retention terms and data contact of an institution")
    public PublicTermsResponse terms(@PathVariable String slug) {
        Organization organization = organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)
                .orElseThrow(ApiException::accessDenied);
        String scope = organization.getId().toString();
        ProfileResponse profile = profiles.get(scope);
        return new PublicTermsResponse(slug, profile, PrivacyProfileService.aaipStatus(profile),
                templates.current(scope).terms());
    }
}
