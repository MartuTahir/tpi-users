package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One RETIRED version in the public, nothing-ever-deleted history (DEC-T14).
 * Liviano: no section/summary text, which stays behind the single-version endpoint.
 *
 * @param versionCode the public version identifier
 * @param status the lifecycle status (always RETIRED here)
 * @param effectiveFrom when this version became ACTIVE
 * @param retiredAt when this version was retired
 * @param changeSummary the change summary, resolved to the requested locale
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsHistoryEntryResponse(
        @JsonProperty("version_code") String versionCode,
        TermsVersionStatus status,
        @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("retired_at") Instant retiredAt,
        @JsonProperty("change_summary") String changeSummary) {
}
