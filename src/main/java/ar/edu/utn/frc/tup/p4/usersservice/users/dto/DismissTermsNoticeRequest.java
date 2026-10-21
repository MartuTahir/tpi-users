package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Body of {@code POST /me/terms/dismiss-notice}. Optional: null means the
 * current ACTIVE version; the upcoming SCHEDULED version's own code marks
 * that one seen instead.
 *
 * @param versionCode the version seen, or {@code null} for the ACTIVE one
 */
public record DismissTermsNoticeRequest(@JsonProperty("version_code") String versionCode) {
}
