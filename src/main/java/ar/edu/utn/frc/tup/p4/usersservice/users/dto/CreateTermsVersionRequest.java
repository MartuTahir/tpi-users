package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.Map;

/**
 * Body of {@code POST admin/legal/terms-versions}: a new DRAFT with its content.
 *
 * @param versionCode the admin-chosen public identifier, as {@code vX.Y.Z}; must not already be live
 * @param sections legal text, keyed by role then locale; the fallback locale is mandatory
 * @param changeSummary the change summary, keyed by locale; the fallback locale is mandatory
 */
@SuppressWarnings("PMD.CommentSize")
public record CreateTermsVersionRequest(
        // DEC-T18: every version created from here on must be `vX.Y.Z` - the only
        // format SemanticVersion's regressive-code check can actually rely on;
        // the legacy bare `vN` form it still parses is for pre-existing data only.
        @NotBlank @Pattern(regexp = "^v\\d+\\.\\d+\\.\\d+$", message = "versionCode must be in the vX.Y.Z format")
        @JsonProperty("version_code") String versionCode,
        @NotNull @NotEmpty Map<Role, Map<String, String>> sections,
        @NotNull @NotEmpty @JsonProperty("change_summary") Map<String, String> changeSummary) {
}
