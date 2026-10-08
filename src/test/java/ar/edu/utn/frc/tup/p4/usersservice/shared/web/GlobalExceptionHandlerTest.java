package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    @Test
    void validation_details_use_wire_names_for_nested_annotated_fields_and_fallback() {
        ValidationRequest target = new ValidationRequest(null, new Profile(null), null);
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(target, "request");
        bindingResult.rejectValue("firstNames", "NotBlank", "must not be blank");
        bindingResult.rejectValue("profileDetails.firstName", "NotBlank", "must not be blank");
        bindingResult.rejectValue("unannotatedName", "NotBlank", "must not be blank");
        MethodArgumentNotValidException exception = new MethodArgumentNotValidException(null, bindingResult);

        ProblemDetail problem = new GlobalExceptionHandler().validation(
                exception, new MockHttpServletRequest());

        assertThat(problem.getDetail()).isEqualTo("first_names: must not be blank; "
                + "profile_details.first_name: must not be blank; "
                + "unannotatedName: must not be blank");
    }

    private record ValidationRequest(
            @JsonProperty("first_names") String firstNames,
            @JsonProperty("profile_details") Profile profileDetails,
            String unannotatedName) { }

    private record Profile(@JsonProperty("first_name") String firstName) { }

    @Test
    void invalid_credentials_does_not_reveal_the_cause() {
        // Anti-enumeration: ONE message for "no such e-mail" and for "wrong
        // password". If they differed, an attacker could tell which e-mails are
        // registered just by reading the error.
        assertThat(ApiException.invalidCredentials().getMessage())
                .doesNotContainIgnoringCase("does not exist", "not found", "unknown", "no such");
    }

    @Test
    void invalid_code_does_not_tell_expired_from_wrong() {
        assertThat(ApiException.invalidCode().getMessage())
                .isEqualTo("The code is wrong or has expired.");
    }

    @Test
    void pending_account_carries_the_status_in_the_body() {
        // The frontend needs it to decide which screen to show.
        assertThat(ApiException.pendingAccount(AccountStatus.PENDING_COURSE).getExtras())
                .containsEntry("account_status", "PENDING_COURSE");
    }

    @Test
    void too_many_attempts_uses_the_type_shared_with_the_gateway() {
        // DEC-24: the frontend has a single handling branch.
        ApiException ex = ApiException.tooManyAttempts(Duration.ofMinutes(15));
        assertThat(ex.getType().toString()).endsWith("/too-many-attempts");
        assertThat(ex.getStatus().value()).isEqualTo(429);
        assertThat(ex.getExtras()).containsEntry("retry_after_seconds", 900L);
    }

    @Test
    void a_rate_limit_error_still_sets_the_Retry_After_header() {
        var ex = ApiException.tooManyAttempts(Duration.ofSeconds(900));
        var response = new GlobalExceptionHandler().api(ex, new MockHttpServletRequest());

        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("900");
    }

    @Test
    void unsupported_media_type_returns_415_with_unsupported_media_type_problem_type() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        HttpMediaTypeNotSupportedException ex = new HttpMediaTypeNotSupportedException("text/plain is not supported");

        ProblemDetail problem = new GlobalExceptionHandler().mediaTypeNotSupported(ex, request);

        assertThat(problem.getStatus()).isEqualTo(415);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.UNSUPPORTED_MEDIA_TYPE);
        assertThat(problem.getType()).isEqualTo(URI.create("https://tpi.utn.frc/errors/unsupported-media-type"));
        assertThat(problem.getTitle()).isEqualTo("Unsupported media type");
        assertThat(problem.getInstance()).isEqualTo(URI.create("/api/users/by-emails"));
    }

    @Test
    void unreadable_body_returns_400_with_validation_problem_type() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "Malformed JSON", (HttpInputMessage) null);

        ProblemDetail problem = new GlobalExceptionHandler().unreadableBody(ex, request);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(problem.getTitle()).isEqualTo("Invalid request");
    }
}
