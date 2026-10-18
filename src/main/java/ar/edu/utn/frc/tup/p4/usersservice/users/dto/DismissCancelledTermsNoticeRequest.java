package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /me/terms/dismiss-cancelled-notice} (DEC-T24).
 * Required, unlike {@link DismissTermsNoticeRequest}: there is no sensible
 * default version to fall back to for a cancellation notice.
 *
 * @param versionCode the cancelled version the notice was shown for
 */
public record DismissCancelledTermsNoticeRequest(
        @NotBlank @Size(max = DismissCancelledTermsNoticeRequest.MAX_VERSION_CODE_LENGTH)
        @JsonProperty("version_code") String versionCode) {

    /** Width of the {@code version_code} columns this value can end up in. */
    public static final int MAX_VERSION_CODE_LENGTH = 50;
}
