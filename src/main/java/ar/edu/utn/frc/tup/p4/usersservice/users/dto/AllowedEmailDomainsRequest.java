package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Complete replacement for an organization's allowed email domain list.
 *
 * @param allowedEmailDomains replacement domain list
 */
public record AllowedEmailDomainsRequest(
        @NotNull @Size(max = EmailDomains.MAX_DOMAIN_COUNT) @JsonProperty("allowed_email_domains")
        List<@NotBlank @Size(max = EmailDomains.MAX_DOMAIN_LENGTH)
                @Pattern(regexp = EmailDomains.DOMAIN_PATTERN) String> allowedEmailDomains) {
}
