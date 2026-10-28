package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Complete replacement or impact preview for an organization's domain policy.
 * @param domains domains to allow
 */
public record OrganizationAllowedEmailDomainsRequest(
        @NotNull(message = "La lista de dominios es obligatoria.")
        @Size(max = EmailDomains.MAX_DOMAIN_COUNT, message = "No se pueden indicar más de {max} dominios.")
        @JsonProperty("domains")
        List<@NotBlank(message = "El dominio no puede estar vacío.")
                @Size(max = EmailDomains.MAX_DOMAIN_LENGTH, message = "El dominio supera la longitud permitida.")
                @Pattern(regexp = EmailDomains.DOMAIN_PATTERN,
                        message = "Ingresá un dominio DNS completo, sin comodines.") String> domains) {

    /** Normalize the supplied values before Jakarta Validation checks the DNS form.
     * @param domains requested domains
     */
    public OrganizationAllowedEmailDomainsRequest {
        if (domains != null) {
            domains = EmailDomains.normalizePolicy(domains);
        }
    }
}
