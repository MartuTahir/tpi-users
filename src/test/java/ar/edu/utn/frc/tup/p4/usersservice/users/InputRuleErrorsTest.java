package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserDirectoryService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Issue #159: the input rules of the users module answer {@code errors[]} items,
 * and the developer-facing {@code detail} is exactly what it was before.
 */
class InputRuleErrorsTest {

    private static final java.util.UUID ORGANIZATION_ID =
            java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String PASSWORD = "password";
    private static final String QUERY = "q";
    private static final String UNIT = "unit";

    private static Map<String, Object> item(String field, String code, Map<String, Object> params) {
        return Map.of("field", field, "code", code, "params", params);
    }

    @Test
    void a_short_password_is_too_short_with_the_minimum() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> PasswordPolicy.validate("short"));

        assertThat(error.getMessage()).isEqualTo("The password must be at least 12 characters long.");
        assertThat(error.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR);
        assertThat(error.getErrors()).containsExactly(
                item(PASSWORD, "VALIDATION_TOO_SHORT", Map.of("min", PasswordPolicy.MIN_CHARACTERS, UNIT, "characters")));
    }

    @Test
    void a_missing_password_is_required_with_its_own_detail() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> PasswordPolicy.validate(null));

        assertThat(error.getMessage()).isEqualTo("The password is required.");
        assertThat(error.getStatus().value()).isEqualTo(400);
        assertThat(error.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR);
        assertThat(error.getErrors()).containsExactly(item(PASSWORD, "VALIDATION_REQUIRED", Map.of()));
    }

    @Test
    void a_password_over_the_byte_limit_is_too_long_with_the_maximum() {
        ApiException error = catchThrowableOfType(ApiException.class,
                () -> PasswordPolicy.validate("x".repeat(PasswordPolicy.MAX_BYTES + 1)));

        assertThat(error.getMessage()).startsWith("The password cannot exceed 72 bytes.");
        assertThat(error.getErrors()).containsExactly(
                item(PASSWORD, "VALIDATION_TOO_LONG", Map.of("max", PasswordPolicy.MAX_BYTES, UNIT, "bytes")));
    }

    @Test
    void a_multibyte_password_under_the_character_limit_is_too_long_in_bytes() {
        // 40 characters (above the minimum, below 72) but 80 UTF-8 bytes.
        String accented = "á".repeat(40);
        // Emoji take two chars and four bytes: 20 of them are 40 chars, 80 bytes.
        String emoji = "😀".repeat(20);

        for (String password : List.of(accented, emoji)) {
            ApiException error = catchThrowableOfType(ApiException.class, () -> PasswordPolicy.validate(password));

            assertThat(error.getErrors()).containsExactly(
                    item(PASSWORD, "VALIDATION_TOO_LONG", Map.of("max", 72, UNIT, "bytes")));
        }
    }

    @Test
    void a_common_password_carries_its_own_field_code() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> PasswordPolicy.validate("qwerty123456"));

        assertThat(error).isNotNull();
        assertThat(error.getMessage()).isEqualTo("That password is too common. Choose another one.");
        assertThat(error.getErrors()).containsExactly(item(PASSWORD, "USERS_PASSWORD_TOO_COMMON", Map.of()));
    }

    @Test
    void an_address_outside_the_institutional_domains_lists_them_and_keeps_the_detail() {
        InstitutionalEmailPolicy policy = new InstitutionalEmailPolicy(new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of("frc.utn.edu.ar", "utn.edu.ar"), Duration.ofDays(7))));

        ApiException error = catchThrowableOfType(ApiException.class, () -> policy.validate("ana@gmail.com"));

        assertThat(error.getCode()).isEqualTo(UsersErrorCode.USERS_EMAIL_NOT_WHITELISTED);
        assertThat(error.getMessage())
                .isEqualTo("Registration accepts only institutional e-mails (frc.utn.edu.ar, utn.edu.ar).");
        assertThat(error.getParams()).containsEntry("allowedDomains", List.of("frc.utn.edu.ar", "utn.edu.ar"));
    }

    @Test
    void the_search_term_is_too_short_or_too_long_without_changing_the_detail() {
        UserDirectoryService service = new UserDirectoryService(null);

        ApiException shortTerm = catchThrowableOfType(ApiException.class, () -> service.search("a", 0, 20, ORGANIZATION_ID));
        ApiException longTerm = catchThrowableOfType(ApiException.class, () -> service.search("x".repeat(101), 0, 20, ORGANIZATION_ID));

        assertThat(shortTerm.getMessage()).isEqualTo("q must be 2..100 characters");
        assertThat(shortTerm.getErrors()).containsExactly(item(QUERY, "VALIDATION_TOO_SHORT", Map.of("min", 2, UNIT, "characters")));
        assertThat(longTerm.getMessage()).isEqualTo("q must be 2..100 characters");
        assertThat(longTerm.getErrors()).containsExactly(item(QUERY, "VALIDATION_TOO_LONG", Map.of("max", 100, UNIT, "characters")));
    }

    @Test
    void a_missing_or_blank_search_term_is_required() {
        UserDirectoryService service = new UserDirectoryService(null);

        for (String blank : java.util.Arrays.asList(null, "", "   ")) {
            ApiException error = catchThrowableOfType(ApiException.class, () -> service.search(blank, 0, 20, ORGANIZATION_ID));

            assertThat(error.getMessage()).isEqualTo("q is required.");
            assertThat(error.getStatus().value()).isEqualTo(400);
            assertThat(error.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR);
            assertThat(error.getErrors()).containsExactly(item(QUERY, "VALIDATION_REQUIRED", Map.of()));
        }
    }

    @Test
    void the_directory_paging_and_word_limits_name_their_field() {
        UserDirectoryService service = new UserDirectoryService(null);

        ApiException page = catchThrowableOfType(ApiException.class, () -> service.search("ab", -1, 20, ORGANIZATION_ID));
        ApiException size = catchThrowableOfType(ApiException.class, () -> service.search("ab", 0, 51, ORGANIZATION_ID));
        ApiException words = catchThrowableOfType(ApiException.class, () -> service.search("a1 b2 c3 d4 e5", 0, 20, ORGANIZATION_ID));

        assertThat(page.getErrors()).containsExactly(item("page", "VALIDATION_OUT_OF_RANGE", Map.of("min", 0)));
        assertThat(size.getErrors()).containsExactly(
                item("size", "VALIDATION_OUT_OF_RANGE", Map.of("min", 1, "max", 50)));
        assertThat(words.getMessage()).isEqualTo("q must have at most 4 words");
        assertThat(words.getErrors()).containsExactly(item(QUERY, "VALIDATION_TOO_LONG", Map.of("max", 4, UNIT, "words")));
    }
}
