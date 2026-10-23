package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;

/**
 * Full admin view of a version: every locale at once, for every role and
 * for the change summary (DEC-T16) - the admin edits all languages together.
 *
 * @param id the version's internal id
 * @param versionCode the public version identifier
 * @param status the current lifecycle status
 * @param effectiveFrom when this version became (or will become) ACTIVE
 * @param enforcementDate from when it starts blocking non-acceptors, or {@code null}
 * @param retiredAt when this version was retired, or {@code null}
 * @param createdAt when the version was created
 * @param updatedAt when it last changed (its content, or its schedule), so drafts can be told apart
 * @param sections every role's text, keyed by role then locale
 * @param changeSummary the change summary, keyed by locale
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionAdminResponse(
        String id,
        @JsonProperty("version_code") String versionCode,
        TermsVersionStatus status,
        @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("enforcement_date") Instant enforcementDate,
        @JsonProperty("retired_at") Instant retiredAt,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        Map<Role, Map<String, String>> sections,
        @JsonProperty("change_summary") Map<String, String> changeSummary) {
}
