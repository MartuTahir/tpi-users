package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for onboarding request invariants. */
class OnboardingRequestValidationTest {

    @Test
    void rejectsAnUnconfirmedTour() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var violations = factory.getValidator().validate(new OnboardingRequest(false));

            assertThat(violations).singleElement()
                    .satisfies(violation -> assertThat(violation.getPropertyPath().toString())
                            .isEqualTo("tourOk"));
        }
    }
}
