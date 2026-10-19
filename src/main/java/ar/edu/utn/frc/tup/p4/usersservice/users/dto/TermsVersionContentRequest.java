package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

/**
 * Body shared by create and edit (POST/PATCH {@code admin/legal/terms-versions}):
 * every section, keyed by role then locale, and the change summary, keyed by
 * locale. The fallback locale is mandatory; other locales are optional.
 *
 * @param sections legal text, keyed by role then locale
 * @param changeSummary the change summary, keyed by locale
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionContentRequest(
        @NotNull @NotEmpty Map<Role, Map<String, String>> sections,
        @NotNull @NotEmpty @JsonProperty("change_summary") Map<String, String> changeSummary) {
}
