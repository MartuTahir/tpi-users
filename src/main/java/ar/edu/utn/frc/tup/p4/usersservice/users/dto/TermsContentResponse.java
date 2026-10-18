package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;

/**
 * One terms version resolved to a single locale (DEC-T16): the shape used
 * both for the current version and, nested, for {@code upcoming}.
 *
 * @param versionCode the public version identifier
 * @param effectiveFrom when this version became (or will become) ACTIVE
 * @param enforcementDate from when it starts blocking non-acceptors, or {@code null}
 * @param changeSummary the change summary, resolved to the requested locale
 * @param sections the role sections, resolved to the requested locale
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsContentResponse(
        @JsonProperty("version_code") String versionCode,
        @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("enforcement_date") Instant enforcementDate,
        @JsonProperty("change_summary") String changeSummary,
        Map<Role, String> sections) {
}
