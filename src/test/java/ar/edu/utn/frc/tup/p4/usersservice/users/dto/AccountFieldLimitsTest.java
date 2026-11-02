package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The registration requests stop at the size of the {@code users} columns. */
class AccountFieldLimitsTest {

    private static final String PASSWORD = "Str0ngPassword!";
    private static final String TERMS = "1.0.0";
    private static final String EMAIL = "ana@utn.edu.ar";

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private static String chars(int length) {
        return "a".repeat(length);
    }

    private <T> Set<String> rejectedFields(T request) {
        return validator.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    @Test
    void invited_student_accepts_the_exact_limits() {
        assertThat(rejectedFields(new InvitationRegisterRequest("token", chars(AccountFieldLimits.MAX_NAMES),
                chars(AccountFieldLimits.MAX_NAMES), chars(AccountFieldLimits.MAX_LEGAJO), PASSWORD, TERMS, null,
                "utn"))).isEmpty();
    }

    @Test
    void invited_student_rejects_names_and_legajo_over_the_limit() {
        assertThat(rejectedFields(new InvitationRegisterRequest("token", chars(AccountFieldLimits.MAX_NAMES + 1),
                chars(AccountFieldLimits.MAX_NAMES + 1), chars(AccountFieldLimits.MAX_LEGAJO + 1), PASSWORD, TERMS,
                null, "utn"))).containsExactlyInAnyOrder("firstNames", "lastNames", "legajo");
    }

    @Test
    void invited_staff_rejects_names_over_the_limit() {
        assertThat(rejectedFields(new StaffInvitationRegisterRequest("token", chars(AccountFieldLimits.MAX_NAMES + 1),
                chars(AccountFieldLimits.MAX_NAMES + 1), PASSWORD, PASSWORD, TERMS)))
                .containsExactlyInAnyOrder("firstNames", "lastNames");
    }

    @Test
    void self_registration_rejects_names_and_legajo_over_the_limit() {
        assertThat(rejectedFields(new StudentRegistrationRequest(chars(AccountFieldLimits.MAX_NAMES + 1), "Perez",
                chars(AccountFieldLimits.MAX_LEGAJO + 1), EMAIL, PASSWORD, "code", TERMS)))
                .containsExactlyInAnyOrder("firstNames", "legajo");
        assertThat(rejectedFields(new OrganizationStudentRegistrationRequest("Ana",
                chars(AccountFieldLimits.MAX_NAMES + 1), chars(AccountFieldLimits.MAX_LEGAJO + 1), EMAIL, PASSWORD,
                "code", TERMS, "utn")))
                .containsExactlyInAnyOrder("lastNames", "legajo");
        assertThat(rejectedFields(new StaffRegistrationRequest(chars(AccountFieldLimits.MAX_NAMES + 1), "Perez",
                EMAIL, PASSWORD, TERMS)))
                .containsExactly("firstNames");
    }

    @Test
    void email_over_the_column_size_is_rejected() {
        String longEmail = chars(64) + "@" + chars(60) + "." + chars(60) + "." + chars(60) + "." + chars(10) + ".ar";

        assertThat(rejectedFields(new CreateUserRequest("Ana", "Perez", longEmail, PASSWORD)))
                .containsExactly("email");
    }
}
