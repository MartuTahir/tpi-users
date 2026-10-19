package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/** Counts the effect of replacing one organization's allowed email domains.
 * @param accountsTotal active accounts in the organization
 * @param accountsOutside active accounts outside the proposed domain list
 * @param domainsInUseElsewhere counts in other organizations by domain
 */
public record AllowedEmailDomainsImpactResponse(
        @JsonProperty("accounts_total") long accountsTotal,
        @JsonProperty("accounts_outside") long accountsOutside,
        @JsonProperty("domains_in_use_elsewhere") Map<String, Long> domainsInUseElsewhere) { }
