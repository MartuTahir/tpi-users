package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code errors[]} mechanism of {@link ApiException} and the params of the
 * rule factories (issue #159, PR B). Every rule keeps the text it always had.
 */
class ApiExceptionErrorsTest {

    private static final String FIELD = "field";
    private static final String CODE = "code";
    private static final String PARAMS = "params";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            Clock.fixed(Instant.parse("2026-10-12T15:04:05Z"), ZoneOffset.UTC));

    private static Map<String, Object> item(String field, String code, Map<String, Object> params) {
        return Map.of(FIELD, field, CODE, code, PARAMS, params);
    }

    @Test
    void a_plain_validation_has_no_error_items() {
        assertThat(ApiException.validation("x").getErrors()).isEmpty();
    }

    @Test
    void the_chainable_form_adds_one_item_per_call_in_order() {
        ApiException error = ApiException.validation("bad", "email", UsersErrorCode.VALIDATION_REQUIRED, Map.of())
                .withError("name", UsersErrorCode.VALIDATION_TOO_LONG, Map.of("max", 5));

        assertThat(error.getErrors()).containsExactly(
                item("email", "VALIDATION_REQUIRED", Map.of()),
                item("name", "VALIDATION_TOO_LONG", Map.of("max", 5)));
        assertThat(error.getMessage()).isEqualTo("bad");
        assertThat(error.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR);
    }

    @Test
    void a_taken_organization_name_or_slug_flags_its_own_field() {
        assertThat(ApiException.organizationNameTaken().getErrors())
                .containsExactly(item("name", "USERS_ORGANIZATION_NAME_TAKEN", Map.of()));
        assertThat(ApiException.organizationSlugTaken().getErrors())
                .containsExactly(item("slug", "USERS_ORGANIZATION_SLUG_TAKEN", Map.of()));
    }

    @Test
    void the_handler_writes_the_items_and_keeps_type_title_and_detail() {
        ApiException error = ApiException.outOfRange("Page size must be between 1 and 100.", "size", 1, 100);

        ResponseEntity<ProblemDetail> response = handler.api(error, new MockHttpServletRequest());

        ProblemDetail body = response.getBody();
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(body.getType()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(body.getTitle()).isEqualTo("Invalid request");
        assertThat(body.getDetail()).isEqualTo("Page size must be between 1 and 100.");
        assertThat(body.getProperties()).containsEntry(CODE, "VALIDATION_ERROR");
        assertThat(body.getProperties().get("errors")).isEqualTo(
                List.of(item("size", "VALIDATION_OUT_OF_RANGE", Map.of("min", 1, "max", 100))));
    }

    @Test
    void a_business_rule_answers_an_empty_errors_array() {
        ProblemDetail body = handler.api(ApiException.lastAdmin(), new MockHttpServletRequest()).getBody();

        assertThat(body.getProperties().get("errors")).isEqualTo(List.of());
    }

    @Test
    void length_and_range_helpers_carry_their_bounds() {
        assertThat(ApiException.tooShort("d", "password", 12, ApiException.UNIT_CHARACTERS).getErrors())
                .containsExactly(item("password", "VALIDATION_TOO_SHORT", Map.of("min", 12, "unit", "characters")));
        assertThat(ApiException.tooLong("d", "q", 100, ApiException.UNIT_CHARACTERS).getErrors())
                .containsExactly(item("q", "VALIDATION_TOO_LONG", Map.of("max", 100, "unit", "characters")));
        assertThat(ApiException.belowMinimum("d", "page", 0).getErrors())
                .containsExactly(item("page", "VALIDATION_OUT_OF_RANGE", Map.of("min", 0)));
        assertThat(ApiException.required("d", "email").getErrors())
                .containsExactly(item("email", "VALIDATION_REQUIRED", Map.of()));
        assertThat(ApiException.invalidFormat("d", "refreshToken").getErrors())
                .containsExactly(item("refreshToken", "VALIDATION_INVALID_FORMAT", Map.of()));
        assertThat(ApiException.containsHtml("d", "city").getErrors())
                .containsExactly(item("city", "USERS_CONTAINS_HTML", Map.of()));
    }

    @Test
    void an_invalid_value_lists_the_allowed_ones_sorted_and_never_the_value_sent() {
        ApiException error = ApiException.invalidValue("Invalid staff role: 'SECRET'.", "role",
                List.of("PROFESSOR", "ADMIN"));

        assertThat(error.getErrors())
                .containsExactly(item("role", "VALIDATION_INVALID_VALUE", Map.of("allowed", List.of("ADMIN", "PROFESSOR"))));
        assertThat(error.getErrors().toString()).doesNotContain("SECRET");
    }

    @Test
    void the_password_rules_name_their_field() {
        assertThat(ApiException.passwordTooCommon("d").getErrors())
                .containsExactly(item("password", "USERS_PASSWORD_TOO_COMMON", Map.of()));
        assertThat(ApiException.passwordMismatch("The password confirmation does not match.").getErrors())
                .containsExactly(item("password_confirmation", "USERS_PASSWORD_MISMATCH", Map.of()));
        assertThat(ApiException.passwordSameAsCurrent("d").getErrors())
                .containsExactly(item("new_password", "USERS_PASSWORD_SAME_AS_CURRENT", Map.of()));
    }

    @Test
    void the_business_rules_carry_their_own_code_and_params_and_no_items() {
        ApiException terms = ApiException.termsVersionOutdated("old", "v3");
        assertThat(terms.getCode()).isEqualTo(UsersErrorCode.USERS_TERMS_VERSION_OUTDATED);
        assertThat(terms.getParams()).containsEntry("currentVersion", "v3");
        assertThat(terms.getMessage()).isEqualTo("old");
        assertThat(terms.getErrors()).isEmpty();

        assertThat(ApiException.cannotDeactivateSelf("d", "ADMIN").getParams()).containsEntry("role", "ADMIN");
        assertThat(ApiException.cannotChangeOwnRole("d", "GESTOR").getParams()).containsEntry("role", "GESTOR");
        assertThat(ApiException.cannotCloseCurrentSession("d").getCode())
                .isEqualTo(UsersErrorCode.USERS_CANNOT_CLOSE_CURRENT_SESSION);
        assertThat(ApiException.onboardingTourIncomplete("d").getCode())
                .isEqualTo(UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE);
    }

    @Test
    void the_whitelist_error_lists_the_allowed_domains_and_keeps_the_detail() {
        ApiException error = ApiException.emailNotWhitelisted("Registration accepts only institutional e-mails (a.b).",
                List.of("a.b", "c.d"));

        assertThat(error.getParams()).containsEntry("allowedDomains", List.of("a.b", "c.d"));
        assertThat(error.getMessage()).isEqualTo("Registration accepts only institutional e-mails (a.b).");
    }

    @Test
    void the_allowed_domains_are_sorted_whatever_the_collection_order() {
        Set<String> unordered = new LinkedHashSet<>(List.of("z.utn.edu.ar", "a.utn.edu.ar", "m.utn.edu.ar"));

        assertThat(ApiException.emailNotWhitelisted("d", unordered).getParams())
                .containsEntry("allowedDomains", List.of("a.utn.edu.ar", "m.utn.edu.ar", "z.utn.edu.ar"));
    }

    @Test
    void the_whitelist_state_conflicts_carry_their_own_code_and_no_email_item() {
        String meantime = "The email was authorized in the meantime. Reload and try again.";
        String otherRole = "The email is already authorized under another role. "
                + "Remove it from the whitelist before approving this request.";
        String resolved = "The request has already been resolved.";
        Map<ApiException, UsersErrorCode> conflicts = Map.of(
                ApiException.emailAlreadyWhitelisted(meantime), UsersErrorCode.USERS_EMAIL_ALREADY_WHITELISTED,
                ApiException.emailWhitelistedUnderOtherRole(otherRole),
                UsersErrorCode.USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE,
                ApiException.whitelistRequestAlreadyResolved(resolved),
                UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED);

        conflicts.forEach((error, code) -> {
            ProblemDetail body = handler.api(error, new MockHttpServletRequest()).getBody();
            assertThat(body.getStatus()).isEqualTo(400);
            assertThat(body.getType()).isEqualTo(ErrorTypes.VALIDATION);
            assertThat(body.getTitle()).isEqualTo("Invalid request");
            assertThat(body.getProperties()).containsEntry(CODE, code.name())
                    .containsEntry(PARAMS, Map.of())
                    .containsEntry("errors", List.of());
        });
        assertThat(ApiException.emailAlreadyWhitelisted(meantime).getMessage()).isEqualTo(meantime);
        assertThat(ApiException.emailWhitelistedUnderOtherRole(otherRole).getMessage()).isEqualTo(otherRole);
        assertThat(ApiException.whitelistRequestAlreadyResolved(resolved).getMessage()).isEqualTo(resolved);
    }

    @Test
    void media_rejections_report_reason_and_limits_without_changing_the_detail() {
        ApiException size = ApiException.invalidAvatar("The avatar must be between 1 byte and 5 MB.",
                MediaRejection.sizeOutOfRange(5L));
        ApiException type = ApiException.invalidAsset("Allowed content types: x.",
                MediaRejection.contentTypeNotAllowed(List.of("image/png", "image/jpeg")));
        ApiException mismatch = ApiException.invalidBanner("no",
                MediaRejection.contentMismatch(List.of("image/png")));

        assertThat(size.getParams()).containsEntry("reason", "SIZE_OUT_OF_RANGE").containsEntry("max", 5L);
        assertThat(size.getMessage()).isEqualTo("The avatar must be between 1 byte and 5 MB.");
        assertThat(type.getParams()).containsEntry("reason", "CONTENT_TYPE_NOT_ALLOWED")
                .containsEntry("allowedTypes", List.of("image/jpeg", "image/png"));
        assertThat(mismatch.getParams()).containsEntry("reason", "CONTENT_MISMATCH")
                .containsEntry("allowedTypes", List.of("image/png"));
        assertThat(size.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_AVATAR);
        assertThat(type.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_ASSET);
        assertThat(mismatch.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_BANNER);
    }

    @Test
    void an_entity_invariant_can_name_its_business_code_or_its_invalid_field() {
        ProblemDetail tour = handler.invalidUserData(new InvalidUserDataException("tour",
                UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE), new MockHttpServletRequest());
        ProblemDetail github = handler.invalidUserData(new InvalidUserDataException("Invalid GitHub username.",
                "github_username", UsersErrorCode.VALIDATION_INVALID_FORMAT), new MockHttpServletRequest());

        assertThat(tour.getProperties()).containsEntry(CODE, "USERS_ONBOARDING_TOUR_INCOMPLETE")
                .containsEntry("errors", List.of());
        assertThat(tour.getDetail()).isEqualTo("tour");
        assertThat(github.getProperties()).containsEntry(CODE, "VALIDATION_ERROR");
        assertThat(github.getProperties().get("errors")).isEqualTo(
                List.of(item("github_username", "VALIDATION_INVALID_FORMAT", Map.of())));
        assertThat(github.getProperties()).containsEntry(PARAMS, Map.of());
        assertThat(tour.getProperties()).containsEntry(PARAMS, Map.of());
    }

    @Test
    void an_entity_invariant_carries_its_params_and_its_field_params() {
        ProblemDetail business = handler.invalidUserData(new InvalidUserDataException("rule",
                UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE, Map.of("step", 3)), new MockHttpServletRequest());
        ProblemDetail field = handler.invalidUserData(new InvalidUserDataException("too long",
                "bio", UsersErrorCode.VALIDATION_TOO_LONG, Map.of("max", 5)), new MockHttpServletRequest());

        assertThat(business.getStatus()).isEqualTo(400);
        assertThat(business.getType()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(business.getProperties()).containsEntry(PARAMS, Map.of("step", 3))
                .containsEntry("errors", List.of());
        assertThat(field.getProperties()).containsEntry(CODE, "VALIDATION_ERROR")
                .containsEntry(PARAMS, Map.of());
        assertThat(field.getProperties().get("errors")).isEqualTo(
                List.of(item("bio", "VALIDATION_TOO_LONG", Map.of("max", 5))));
    }

    @Test
    void an_input_that_is_not_a_json_property_has_no_errors_item() {
        ApiException error = ApiException.invalidFormat("refreshToken must be a UUID");

        assertThat(error.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR);
        assertThat(error.getStatus().value()).isEqualTo(400);
        assertThat(error.getMessage()).isEqualTo("refreshToken must be a UUID");
        assertThat(error.getErrors()).isEmpty();
    }

    @Test
    void reflected_passes_null_and_values_up_to_the_cap_through_unchanged() {
        String atCap = "a".repeat(ApiException.MAX_REFLECTED);

        assertThat(ApiException.reflected(null)).isNull();
        assertThat(ApiException.reflected("short")).isEqualTo("short");
        assertThat(ApiException.reflected(atCap)).isEqualTo(atCap);
    }

    @Test
    void reflected_cuts_a_longer_value_and_marks_the_cut() {
        String over = "a".repeat(ApiException.MAX_REFLECTED + 1);

        assertThat(ApiException.reflected(over)).isEqualTo("a".repeat(ApiException.MAX_REFLECTED) + "...");
    }

    @Test
    void reflected_never_splits_a_surrogate_pair_at_the_cut() {
        String emoji = "😀";
        String crossing = "x".repeat(ApiException.MAX_REFLECTED - 1) + emoji + "extra";

        String capped = ApiException.reflected(crossing);

        assertThat(capped).isEqualTo("x".repeat(ApiException.MAX_REFLECTED - 1) + emoji + "...");
        assertThat(capped.codePoints().noneMatch(cp -> Character.getType(cp) == Character.SURROGATE)).isTrue();
        assertThat(ApiException.reflected(emoji.repeat(ApiException.MAX_REFLECTED)))
                .isEqualTo(emoji.repeat(ApiException.MAX_REFLECTED));
    }

    @Test
    void length_limits_name_the_unit_they_are_counted_in() {
        assertThat(ApiException.tooLong("d", "password", 72, ApiException.UNIT_BYTES).getErrors())
                .containsExactly(item("password", "VALIDATION_TOO_LONG", Map.of("max", 72, "unit", "bytes")));
        assertThat(ApiException.tooShort("d", "password", 12, ApiException.UNIT_CHARACTERS).getErrors())
                .containsExactly(item("password", "VALIDATION_TOO_SHORT", Map.of("min", 12, "unit", "characters")));
    }

    @Test
    void the_spanish_github_errors_name_the_provider_and_keep_their_text() {
        ApiException unavailable = ApiException.githubEmailUnavailable();
        ApiException permission = ApiException.githubEmailPermissionRequired();

        assertThat(unavailable.getParams()).containsEntry("provider", "GITHUB");
        assertThat(unavailable.getMessage()).isEqualTo("GitHub no devolvió un correo principal verificado.");
        assertThat(permission.getParams()).containsEntry("provider", "GITHUB");
        assertThat(ApiException.providerAlreadyLinked(GitProvider.BITBUCKET).getParams())
                .containsEntry("provider", "BITBUCKET");
        assertThat(ApiException.providerAccountTaken(GitProvider.GITHUB).getParams())
                .containsEntry("provider", "GITHUB");
        assertThat(ApiException.emailMismatch(GitProvider.GITHUB, "u", "a@b.c", "d@e.f").getParams())
                .containsEntry("provider", "GITHUB");
    }
}
