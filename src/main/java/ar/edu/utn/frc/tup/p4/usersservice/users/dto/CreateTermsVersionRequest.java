package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

/**
 * Body of {@code POST admin/legal/terms-versions}: a new DRAFT with its content.
 *
 * @param versionCode the admin-chosen public identifier; must not already be live
 * @param sections legal text, keyed by role then locale; the fallback locale is mandatory
 * @param changeSummary the change summary, keyed by locale; the fallback locale is mandatory
 */
@SuppressWarnings("PMD.CommentSize")
public record CreateTermsVersionRequest(
        @NotBlank @JsonProperty("version_code") String versionCode,
        @NotNull @NotEmpty Map<Role, Map<String, String>> sections,
        @NotNull @NotEmpty @JsonProperty("change_summary") Map<String, String> changeSummary) {
}
