package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.BatchEmailStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserBatchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 2 tests: structural Bean Validation on {@link ByEmailsRequest},
 * programmatic per-element email validation, and snake_case wire format of
 * {@link UserBatchResponse}.
 */
class ByEmailsDtoTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void structural_validation_accepts_empty_and_up_to_500_elements() {
        assertThat(validator.validate(new ByEmailsRequest(List.of()))).isEmpty();

        List<String> fiveHundred = IntStream.range(0, 500)
                .mapToObj(i -> "user" + i + "@utn.edu.ar")
                .toList();
        assertThat(validator.validate(new ByEmailsRequest(fiveHundred))).isEmpty();
    }

    @Test
    void structural_validation_rejects_null_list_over_500_and_null_element_with_indexed_path() {
        assertThat(validator.validate(new ByEmailsRequest(null)))
                .extracting(v -> v.getPropertyPath().toString())
                .containsExactly("emails");

        List<String> fiveHundredOne = IntStream.range(0, 501)
                .mapToObj(i -> "user" + i + "@utn.edu.ar")
                .toList();
        assertThat(validator.validate(new ByEmailsRequest(fiveHundredOne)))
                .extracting(v -> v.getPropertyPath().toString())
                .containsExactly("emails");

        List<String> withNullElement = new ArrayList<>(List.of("a@utn.edu.ar", "b@utn.edu.ar"));
        withNullElement.add(1, null);
        Set<ConstraintViolation<ByEmailsRequest>> violations =
                validator.validate(new ByEmailsRequest(withNullElement));
        assertThat(violations)
                .extracting(v -> v.getPropertyPath().toString())
                .anyMatch(path -> path.startsWith("emails[1]"));
    }

    @Test
    void per_element_candidate_rule_matches_plan_matrix() {
        assertThat(UserBatchService.isValidEmailElement(validator, "a@b")).isTrue();
        assertThat(UserBatchService.isValidEmailElement(validator, "a@b.c")).isTrue();
        assertThat(UserBatchService.isValidEmailElement(validator, "A@B.COM")).isTrue();
        assertThat(UserBatchService.isValidEmailElement(validator, "x+tag@dominio.com")).isTrue();
        assertThat(UserBatchService.isValidEmailElement(validator, "jose@ñandú.com")).isTrue();
        assertThat(UserBatchService.isValidEmailElement(validator, "josé@dominio.com")).isTrue();

        String local64 = String.join("", Collections.nCopies(64, "a"));
        String domain189 = String.join("", Collections.nCopies(60, "b")) + "."
                + String.join("", Collections.nCopies(60, "c")) + "."
                + String.join("", Collections.nCopies(60, "d")) + ".edu.ar";
        String exact254 = local64 + "@" + domain189;
        assertThat(exact254).hasSize(254);
        assertThat(UserBatchService.isValidEmailElement(validator, exact254)).isTrue();

        String over254 = exact254 + "x";
        assertThat(over254).hasSize(255);
        assertThat(UserBatchService.isValidEmailElement(validator, over254)).isFalse();

        assertThat(UserBatchService.isValidEmailElement(validator, "")).isFalse();
        assertThat(UserBatchService.isValidEmailElement(validator, "   ")).isFalse();
        assertThat(UserBatchService.isValidEmailElement(validator, " a@b.com")).isFalse();
        assertThat(UserBatchService.isValidEmailElement(validator, "a@b.com ")).isFalse();
        assertThat(UserBatchService.isValidEmailElement(validator, "not-an-email")).isFalse();
        assertThat(UserBatchService.isValidEmailElement(validator, null)).isFalse();
    }

    @Test
    void response_serializes_with_snake_case_fields_and_four_statuses() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        UserBatchResponse row = new UserBatchResponse(
                "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
                "ana@example.edu",
                "Ana",
                "Pérez",
                "Ana Pérez",
                Role.STUDENT,
                AccountStatus.ACTIVE,
                Instant.parse("2026-10-05T20:15:30Z"),
                BatchEmailStatus.REGISTERED);

        String json = mapper.writeValueAsString(row);
        assertThat(json)
                .contains("\"user_id\":")
                .contains("\"first_name\":")
                .contains("\"last_name\":")
                .contains("\"full_name\":")
                .contains("\"account_status\":\"ACTIVE\"")
                .contains("\"last_login_at\":")
                .contains("\"status\":\"REGISTERED\"")
                .doesNotContain("userId", "firstName", "lastName", "fullName", "accountStatus", "lastLoginAt");

        assertThat(BatchEmailStatus.values()).containsExactly(
                BatchEmailStatus.REGISTERED,
                BatchEmailStatus.INVITED,
                BatchEmailStatus.NOT_FOUND,
                BatchEmailStatus.INVALID);
    }
}
