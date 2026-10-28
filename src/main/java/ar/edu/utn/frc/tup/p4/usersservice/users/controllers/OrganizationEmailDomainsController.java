package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AllowedEmailDomainsImpactResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationAllowedEmailDomainsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationEmailDomainsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEmailDomainsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reads the signed-in person's organization domain policy. */
@RestController
@RequestMapping("${app.api.private-path}/me/organization/allowed-email-domains")
@Tag(name = "Organization settings", description = "Settings visible in the current organization context.")
@PreAuthorize("principal.isPerson()")
public class OrganizationEmailDomainsController {

    /** Organization-domain read service. */
    private final OrganizationEmailDomainsService domains;

    /**
     * Creates the organization settings controller.
     *
     * @param emailDomainsService current-organization domain query
     */
    public OrganizationEmailDomainsController(OrganizationEmailDomainsService emailDomainsService) {
        this.domains = emailDomainsService;
    }

    /** Returns the caller's organization email-domain policy.
     * @param principal authenticated person
     * @return the allowed domain list, empty when unrestricted
     */
    @GetMapping
    @Operation(summary = "Reads allowed email domains in the current organization")
    public OrganizationEmailDomainsResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return domains.mine(principal.id());
    }

    /** Replaces the current organization's allowed email domains.
     * @param principal authenticated organization person
     * @param request complete replacement list
     * @return saved policy
     */
    @PutMapping
    @Operation(summary = "Replaces allowed email domains in the current organization")
    public OrganizationEmailDomainsResponse replace(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody OrganizationAllowedEmailDomainsRequest request) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return domains.replaceMine(principal.id(), request);
    }

    /** Previews account impact and shared-domain usage for a proposed policy.
     * @param principal authenticated organization person
     * @param request proposed domain list
     * @return scoped account counts and domain usage counts
     */
    @PostMapping("/impact")
    @Operation(summary = "Previews the impact of allowed email domains")
    public AllowedEmailDomainsImpactResponse impact(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody OrganizationAllowedEmailDomainsRequest request) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return domains.impact(principal.id(), request);
    }
}
