package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Issue #159: image rules say why an upload was refused ({@code params.reason},
 * {@code allowedTypes}, {@code max}) and the social-link rules name their field,
 * both with the same {@code detail} they always had.
 */
class MediaAndLinkErrorsTest {

    private static final List<String> IMAGE_TYPES = List.of("image/jpeg", "image/png", "image/webp");
    private static final String SOCIAL_LINKS = "social_links";

    private static Map<String, Object> item(String code, Map<String, Object> params) {
        return Map.of("field", SOCIAL_LINKS, "code", code, "params", params);
    }

    @Test
    void an_avatar_with_a_disallowed_type_lists_the_allowed_ones() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> AvatarRules.extensionFor("image/gif"));

        assertThat(error.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_AVATAR);
        assertThat(error.getMessage()).isEqualTo("Allowed content types: image/jpeg, image/png, image/webp.");
        assertThat(error.getParams()).containsEntry("reason", "CONTENT_TYPE_NOT_ALLOWED")
                .containsEntry("allowedTypes", IMAGE_TYPES);
    }

    @Test
    void an_avatar_outside_the_size_range_reports_the_ceiling() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> AvatarRules.requireAllowedSize(0));

        assertThat(error.getMessage()).isEqualTo("The avatar must be between 1 byte and 5 MB.");
        assertThat(error.getParams()).containsEntry("reason", "SIZE_OUT_OF_RANGE")
                .containsEntry("max", AvatarRules.MAX_BYTES);
    }

    @Test
    void a_banner_reports_the_same_reasons_under_its_own_code() {
        ApiException type = catchThrowableOfType(ApiException.class, () -> BannerRules.extensionFor("text/plain"));
        ApiException size = catchThrowableOfType(ApiException.class,
                () -> BannerRules.requireAllowedSize(AvatarRules.MAX_BYTES + 1));

        assertThat(type.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_BANNER);
        assertThat(type.getParams()).containsEntry("allowedTypes", IMAGE_TYPES);
        assertThat(size.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_BANNER);
        assertThat(size.getMessage()).isEqualTo("The banner must be between 1 byte and 5 MB.");
        assertThat(size.getParams()).containsEntry("max", AvatarRules.MAX_BYTES);
    }

    @Test
    void two_links_for_the_same_network_are_an_invalid_value_of_social_links() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> SocialLinks.normalize(
                List.of("https://github.com/ana", "https://github.com/bea", "https://example.com")));

        assertThat(error.getMessage())
                .isEqualTo("Only one link per network is allowed: LinkedIn, GitHub, Instagram and one website.");
        assertThat(error.getErrors()).containsExactly(item("VALIDATION_INVALID_VALUE", Map.of()));
    }

    @Test
    void a_link_with_html_credentials_or_a_foreign_scheme_gets_a_generic_field_code() {
        ApiException html = catchThrowableOfType(ApiException.class, () -> SocialLinks.normalize(List.of("<b>x</b>")));
        ApiException credentials = catchThrowableOfType(ApiException.class,
                () -> SocialLinks.normalize(List.of("https://user:pw@example.com")));
        ApiException scheme = catchThrowableOfType(ApiException.class,
                () -> SocialLinks.normalize(List.of("ftp://example.com/x")));

        assertThat(html.getMessage()).isEqualTo("A social link cannot contain HTML.");
        assertThat(html.getErrors()).containsExactly(item("USERS_CONTAINS_HTML", Map.of()));
        assertThat(credentials.getMessage()).isEqualTo("A social link cannot contain credentials.");
        assertThat(credentials.getErrors()).containsExactly(item("VALIDATION_INVALID_VALUE", Map.of()));
        assertThat(scheme.getMessage()).isEqualTo("A social link must be an http or https address.");
        assertThat(scheme.getErrors()).containsExactly(item("VALIDATION_INVALID_FORMAT", Map.of()));
    }

    @Test
    void a_link_over_the_length_limit_is_too_long_in_characters() {
        int max = UserProfileDetails.SOCIAL_LINK_MAX_LENGTH;
        ApiException error = catchThrowableOfType(ApiException.class,
                () -> SocialLinks.normalize(List.of("https://example.com/" + "a".repeat(max))));

        assertThat(error.getMessage()).isEqualTo("A social link cannot exceed " + max + " characters.");
        assertThat(error.getErrors()).containsExactly(
                item("VALIDATION_TOO_LONG", Map.of("max", max, "unit", ApiException.UNIT_CHARACTERS)));
    }
}
