package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request bodies that carry the organization slug through public entry flows. */
public final class OrganizationAuthRequests {

    /** JSON field used to select an organization. */
    private static final String ORGANIZATION_SLUG = "organization_slug";

    public record Login(@NotBlank @Email String email, @NotBlank String password,
                        @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record Refresh(@NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record GoogleLogin(@NotBlank @Size(max = GoogleIdentityVerifier.MAX_CREDENTIAL_LENGTH) String credential,
                              @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record VerifyTwoFactor(@NotBlank @JsonProperty("challenge_id") String challengeId,
                                  @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code,
                                  @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) {
        /** Normalizes the submitted code before validation and verification.
         * @param challengeId the open challenge identifier.
         * @param code the code supplied by the account holder.
         * @param organizationSlug the selected organization slug.
         */
        public VerifyTwoFactor {
            code = VerifyTwoFactorRequest.tidy(code);
        }

        @Override
        public String toString() {
            return "VerifyTwoFactor[redacted]";
        }
    }

    public record AlternateCode(@NotBlank @JsonProperty("challenge_id") String challengeId,
                                @NotNull DeliveryChannel channel,
                                @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record Reset(@NotBlank @Email String email,
                        @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record ResetConfirm(@NotBlank String token,
                               @NotBlank @JsonProperty("new_password") String newPassword,
                               @NotBlank @JsonProperty(ORGANIZATION_SLUG) String organizationSlug) { }

    public record Activation(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{40,64}") String token,
                             @NotBlank @JsonProperty("organization_slug") String organizationSlug) { }

    public record ResendActivation(@NotBlank @Email String email,
                                   @NotBlank @JsonProperty("organization_slug") String organizationSlug) { }
}
