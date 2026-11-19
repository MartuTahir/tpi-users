package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Activation request bodies scoped to one public organization slug. */
public final class OrganizationActivationRequests {

    /** JSON field used to select an organization. */
    private static final String ORGANIZATION_SLUG = "organization_slug";

    public record Activate(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{40,64}") String token,
                           @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record Resend(@NotBlank @Email String email,
                         @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }
}
