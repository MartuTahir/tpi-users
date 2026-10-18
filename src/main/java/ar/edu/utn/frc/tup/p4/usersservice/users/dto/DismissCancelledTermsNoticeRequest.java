package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Body of {@code POST /me/terms/dismiss-cancelled-notice} (DEC-T24).
 * Required, unlike {@link DismissTermsNoticeRequest}: there is no sensible
 * default version to fall back to for a cancellation notice.
 *
 * @param versionCode the cancelled version the notice was shown for
 */
public record DismissCancelledTermsNoticeRequest(@JsonProperty("version_code") String versionCode) {
}
