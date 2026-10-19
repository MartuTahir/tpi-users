package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Branding values of an organization, as recorded in the branding audit.
 * @param displayName login name, or null to use the organization name
 * @param logoUrl https logo URL, or null
 * @param primaryColor hex brand color, or null
 */
public record OrganizationBranding(
        @JsonProperty("display_name") String displayName,
        @JsonProperty("logo_url") String logoUrl,
        @JsonProperty("primary_color") String primaryColor) {

    /** Accepted logo URL: https, a host without credentials, no whitespace. */
    public static final String LOGO_URL_PATTERN =
            "^https://[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?([/?#][^\\s]*)?$";
    /** Accepted brand color: #RGB or #RRGGBB. */
    public static final String COLOR_PATTERN = "^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$";
    /** Accepted display name: at least one non-blank character. */
    public static final String DISPLAY_NAME_PATTERN = ".*\\S.*";
    /** Maximum display-name length. */
    public static final int MAX_DISPLAY_NAME_LENGTH = 160;
    /** Maximum logo URL length. */
    public static final int MAX_LOGO_URL_LENGTH = 2048;
    /** Maximum color length. */
    public static final int MAX_COLOR_LENGTH = 32;
}
