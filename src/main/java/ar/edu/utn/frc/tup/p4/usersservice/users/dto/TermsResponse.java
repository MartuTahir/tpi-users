package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;

/**
 * The live (or a specific) terms version, resolved to one locale, plus the
 * next SCHEDULED version if there is one (DEC-T11).
 *
 * @param versionCode the public version identifier
 * @param effectiveFrom when this version became (or will become) ACTIVE
 * @param enforcementDate from when it starts blocking non-acceptors, or {@code null}
 * @param changeSummary the change summary, resolved to the requested locale
 * @param sections the role sections, resolved to the requested locale
 * @param upcoming the next SCHEDULED version, resolved the same way, or {@code null}
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsResponse(
        @JsonProperty("version_code") String versionCode,
        @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("enforcement_date") Instant enforcementDate,
        @JsonProperty("change_summary") String changeSummary,
        Map<Role, String> sections,
        TermsContentResponse upcoming) {
}
