package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService.OrganizationPublicResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public organization context required before organization-scoped sign-in. */
@RestController
@RequestMapping("${app.api.public-path}/organizations")
public final class OrganizationPublicController {

    /** Resolves the active organization and its public entry settings. */
    private final OrganizationEntryService organizations;

    /** Creates the public organization context endpoint.
     *
     * @param organizationEntryService organization context resolver
     */
    public OrganizationPublicController(OrganizationEntryService organizationEntryService) {
        this.organizations = organizationEntryService;
    }

    /** Returns branding and entry methods for an active organization.
     *
     * @param slug public organization slug
     * @return public entry context for the selected organization
     */
    @Operation(summary = "Public organization entry context",
            description = "Returns branding and available entry methods without account data.")
    @ApiResponse(responseCode = "200", description = "Public organization context.")
    @ApiResponse(responseCode = "404", description = "Unknown or inactive organization.")
    @GetMapping("/{slug}")
    public OrganizationPublicResponse context(@PathVariable String slug) {
        return organizations.publicContext(slug);
    }
}
