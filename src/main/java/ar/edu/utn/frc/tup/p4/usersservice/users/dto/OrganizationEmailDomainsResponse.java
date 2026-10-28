package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

/**
 * Email-domain policy visible in the caller's own organization context.
 *
 * @param organizationId caller's organization
 * @param allowedEmailDomains domains accepted for new account creation
 */
public record OrganizationEmailDomainsResponse(
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("allowed_email_domains") List<String> allowedEmailDomains) { }
