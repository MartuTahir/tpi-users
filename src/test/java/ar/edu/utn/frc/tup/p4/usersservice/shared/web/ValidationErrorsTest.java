package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ValidationErrorsTest {

    private static Map<String, Object> size(Map<String, Object> attributes, Object value) {
        return ValidationErrors.fromConstraint("name", "Size", attributes, value);
    }

    @Test
    void a_value_below_the_minimum_is_too_short() {
        assertThat(size(Map.of("min", 3, "max", 10), "ab")).containsEntry("code", "VALIDATION_TOO_SHORT")
                .containsEntry("params", Map.of("min", 3));
    }

    @Test
    void a_value_above_the_maximum_is_too_long() {
        assertThat(size(Map.of("min", 0, "max", 3), "abcd")).containsEntry("code", "VALIDATION_TOO_LONG")
                .containsEntry("params", Map.of("max", 3));
    }

    @Test
    void a_value_whose_length_is_unknown_is_never_labelled_too_long() {
        assertThat(size(Map.of("min", 3, "max", 10), 42)).containsEntry("code", "VALIDATION_INVALID_VALUE")
                .containsEntry("params", Map.of());
        assertThat(size(Map.of("max", 10), null)).containsEntry("code", "VALIDATION_INVALID_VALUE");
    }
}
