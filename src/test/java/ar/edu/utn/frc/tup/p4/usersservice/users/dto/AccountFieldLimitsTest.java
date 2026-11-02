package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every registration and user-creation request stops at the size of the {@code users} columns: for
 * each field that has a limit, in each request that carries it, the exact limit is accepted and one
 * more character is refused, and only that field is reported.
 */
class AccountFieldLimitsTest {

    private static final String PASSWORD = "Str0ngPassword!";
    private static final String TERMS = "1.0.0";

    private static final String FIRST_NAMES = "firstNames";
    private static final String LAST_NAMES = "lastNames";
    private static final String LEGAJO = "legajo";
    private static final String EMAIL = "email";

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    /** Builds one request type from the four values that have a limit. */
    @FunctionalInterface
    private interface Builder {
        Object build(String firstNames, String lastNames, String legajo, String email);
    }

    /** One request type, and which of the four limited fields it carries. */
    private record Request(String name, Builder builder, Set<String> fields) { }

    private static final List<Request> REQUESTS = List.of(
            new Request("StudentRegistrationRequest",
                    (first, last, legajo, email) -> new StudentRegistrationRequest(first, last, legajo, email,
                            PASSWORD, "code", TERMS),
                    Set.of(FIRST_NAMES, LAST_NAMES, LEGAJO, EMAIL)),
            new Request("OrganizationStudentRegistrationRequest",
                    (first, last, legajo, email) -> new OrganizationStudentRegistrationRequest(first, last, legajo,
                            email, PASSWORD, "code", TERMS, "utn"),
                    Set.of(FIRST_NAMES, LAST_NAMES, LEGAJO, EMAIL)),
            new Request("StaffRegistrationRequest",
                    (first, last, legajo, email) -> new StaffRegistrationRequest(first, last, email, PASSWORD,
                            TERMS),
                    Set.of(FIRST_NAMES, LAST_NAMES, EMAIL)),
            new Request("InvitationRegisterRequest",
                    (first, last, legajo, email) -> new InvitationRegisterRequest("token", first, last, legajo,
                            PASSWORD, TERMS, null, "utn"),
                    Set.of(FIRST_NAMES, LAST_NAMES, LEGAJO)),
            new Request("StaffInvitationRegisterRequest",
                    (first, last, legajo, email) -> new StaffInvitationRegisterRequest("token", first, last,
                            PASSWORD, PASSWORD, TERMS, "utn", null),
                    Set.of(FIRST_NAMES, LAST_NAMES)),
            new Request("CreateUserRequest",
                    (first, last, legajo, email) -> new CreateUserRequest(first, last, email, PASSWORD),
                    Set.of(FIRST_NAMES, LAST_NAMES, EMAIL)));

    /** Every (request, field) pair that has a limit. */
    static Stream<Arguments> limitedFields() {
        return REQUESTS.stream().flatMap(request -> request.fields().stream()
                .sorted()
                .map(field -> Arguments.of(request.name(), request, field)));
    }

    private static int limitOf(String field) {
        return switch (field) {
            case FIRST_NAMES, LAST_NAMES -> AccountFieldLimits.MAX_NAMES;
            case LEGAJO -> AccountFieldLimits.MAX_LEGAJO;
            default -> AccountFieldLimits.MAX_EMAIL;
        };
    }

    /** A valid value of exactly {@code length} characters for the field. */
    private static String valueOf(String field, int length) {
        if (!EMAIL.equals(field)) {
            return "a".repeat(length);
        }
        // local part 64, domain labels up to 63: 64 + @ + 63 + . + 63 + . + the rest.
        int rest = length - (64 + 1 + 63 + 1 + 63 + 1);
        return "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(rest);
    }

    /** The request with every limited field valid and short, except {@code field}, set to {@code value}. */
    private static Object requestWith(Request request, String field, String value) {
        return request.builder().build(
                FIRST_NAMES.equals(field) ? value : "Ana",
                LAST_NAMES.equals(field) ? value : "Perez",
                LEGAJO.equals(field) ? value : "12345",
                EMAIL.equals(field) ? value : "ana@utn.edu.ar");
    }

    private Set<String> rejectedFields(Object request) {
        return validator.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    @ParameterizedTest(name = "{0}.{2}: the exact limit is accepted")
    @MethodSource("limitedFields")
    void the_exact_limit_is_accepted(String name, Request request, String field) {
        Object atTheLimit = requestWith(request, field, valueOf(field, limitOf(field)));

        assertThat(rejectedFields(atTheLimit)).isEmpty();
    }

    @ParameterizedTest(name = "{0}.{2}: one more character is refused")
    @MethodSource("limitedFields")
    void one_more_character_is_refused_and_only_that_field_is_reported(String name, Request request, String field) {
        Object overTheLimit = requestWith(request, field, valueOf(field, limitOf(field) + 1));

        assertThat(rejectedFields(overTheLimit)).containsExactly(field);
    }

    @Test
    void the_limits_are_the_sizes_of_the_columns_of_the_users_table() throws IOException {
        String table;
        try (InputStream in = AccountFieldLimitsTest.class.getResourceAsStream("/db/migration/V1__users.sql")) {
            table = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(columnSize(table, "first_names")).isEqualTo(AccountFieldLimits.MAX_NAMES);
        assertThat(columnSize(table, "last_names")).isEqualTo(AccountFieldLimits.MAX_NAMES);
        assertThat(columnSize(table, "legajo")).isEqualTo(AccountFieldLimits.MAX_LEGAJO);
        assertThat(columnSize(table, "email")).isEqualTo(AccountFieldLimits.MAX_EMAIL);
    }

    private static int columnSize(String table, String column) {
        Matcher match = Pattern.compile("(?m)^\\s*" + column + "\\s+VARCHAR\\((\\d+)\\)").matcher(table);
        assertThat(match.find()).as("column " + column + " in V1__users.sql").isTrue();
        return Integer.parseInt(match.group(1));
    }
}
