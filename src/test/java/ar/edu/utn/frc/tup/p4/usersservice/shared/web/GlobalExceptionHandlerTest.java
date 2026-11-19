package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidTransitionException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T15:04:05.678Z"), ZoneOffset.UTC);
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(CLOCK);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validation_details_use_wire_names_for_nested_annotated_fields_and_fallback() {
        ValidationRequest target = new ValidationRequest(null, new Profile(null), null);
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(target, "request");
        bindingResult.rejectValue("firstNames", "NotBlank", "must not be blank");
        bindingResult.rejectValue("profileDetails.firstName", "NotBlank", "must not be blank");
        bindingResult.rejectValue("unannotatedName", "NotBlank", "must not be blank");
        MethodArgumentNotValidException exception = new MethodArgumentNotValidException(null, bindingResult);

        ProblemDetail problem = handler.validation(exception, new MockHttpServletRequest());

        assertThat(problem.getDetail()).isEqualTo("first_names: must not be blank; "
                + "profile_details.first_name: must not be blank; "
                + "unannotatedName: must not be blank");
        assertThat(errors(problem)).extracting(e -> e.get("field")).containsExactly(
                "first_names", "profile_details.first_name", "unannotatedName");
        assertThat(errors(problem)).extracting(e -> e.get("code")).containsOnly("VALIDATION_REQUIRED");
    }

    private record ValidationRequest(
            @JsonProperty("first_names") String firstNames,
            @JsonProperty("profile_details") Profile profileDetails,
            String unannotatedName) { }

    private record Profile(@JsonProperty("first_name") String firstName) { }

    @Test
    void bean_validation_failures_become_errors_with_a_code_per_constraint_and_never_echo_the_value() {
        Signup target = new Signup(" ", "sec", "not-an-email", 0, "ab", "a-value-that-is-way-too-long");
        MethodArgumentNotValidException exception = new MethodArgumentNotValidException(null, validate(target));

        ProblemDetail problem = handler.validation(exception, new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.VALIDATION);
        Map<String, Map<String, Object>> byField = errors(problem).stream()
                .collect(java.util.stream.Collectors.toMap(e -> (String) e.get("field"), e -> e));
        assertThat(byField.get("full_name")).containsEntry("code", "VALIDATION_REQUIRED")
                .containsEntry("params", Map.of());
        assertThat(byField.get("secret")).containsEntry("code", "VALIDATION_TOO_SHORT")
                .containsEntry("params", Map.of("min", 5, "unit", ApiException.UNIT_CHARACTERS));
        assertThat(byField.get("email")).containsEntry("code", "VALIDATION_INVALID_FORMAT");
        assertThat(byField.get("age")).containsEntry("code", "VALIDATION_OUT_OF_RANGE")
                .containsEntry("params", Map.of("min", 1L));
        assertThat(byField.get("zip")).containsEntry("code", "VALIDATION_INVALID_FORMAT");
        assertThat(byField.get("nickname")).containsEntry("code", "VALIDATION_TOO_LONG")
                .containsEntry("params", Map.of("max", 10, "unit", ApiException.UNIT_CHARACTERS));
        assertThat(errors(problem).toString())
                .doesNotContain("not-an-email").doesNotContain("a-value-that-is-way-too-long");
        // detail is untouched: "field: message; ..."
        assertThat(problem.getDetail()).contains("full_name: ").contains("; ");
    }

    private record Signup(
            @JsonProperty("full_name") @NotBlank String fullName,
            @Size(min = 5) String secret,
            @Email String email,
            @Min(1) @Max(120) int age,
            @Pattern(regexp = "\\d{5}") String zip,
            @Size(max = 10) String nickname) { }

    private static BeanPropertyBindingResult validate(Object target) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(target, "request");
        new SpringValidatorAdapter(VALIDATOR).validate(target, result);
        return result;
    }

    @Test
    void every_error_carries_code_params_errors_and_timestamp_and_keeps_the_old_fields() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/me");
        request.addHeader("X-Request-Id", "req-1");

        ProblemDetail problem = handler.api(ApiException.pendingAccount(AccountStatus.PENDING_COURSE), request)
                .getBody();

        assertThat(problem.getType()).isEqualTo(ErrorTypes.PENDING_ACCOUNT);
        assertThat(problem.getTitle()).isEqualTo("Account pending validation");
        assertThat(problem.getStatus()).isEqualTo(403);
        assertThat(problem.getDetail()).isEqualTo("The account is not active.");
        assertThat(problem.getInstance()).isEqualTo(URI.create("/api/users/me"));
        assertThat(problem.getProperties())
                .containsEntry("request_id", "req-1")
                .containsEntry("account_status", "PENDING_COURSE")
                .containsEntry("code", "USERS_PENDING_ACCOUNT")
                .containsEntry("params", Map.of("accountStatus", "PENDING_COURSE"))
                .containsEntry("errors", List.of())
                .containsEntry("timestamp", "2026-10-12T15:04:05Z");
    }

    @Test
    void root_extras_are_copied_to_params_in_camel_case() {
        ApiException mismatch = ApiException.emailMismatch(GitProvider.GITHUB, "octocat", "real@frc.utn.edu.ar",
                "me@frc.utn.edu.ar");

        ProblemDetail problem = handler.api(mismatch, new MockHttpServletRequest()).getBody();

        assertThat(problem.getProperties()).containsKeys("provider", "provider_username", "provider_email",
                "account_email");
        assertThat(problem.getProperties().get("params")).isEqualTo(Map.of(
                "provider", "GITHUB", "providerUsername", "octocat",
                "providerEmail", "r***@frc.utn.edu.ar", "accountEmail", "m***@frc.utn.edu.ar"));
    }

    @Test
    void dependency_errors_name_the_dependency_in_params() {
        assertThat(ApiException.storageUnavailable().getParams()).containsEntry("dependency", "storage");
        assertThat(ApiException.courseUnavailable().getParams()).containsEntry("dependency", "courses");
        assertThat(ApiException.googleUnavailable().getParams()).containsEntry("dependency", "google");
        assertThat(ApiException.providerUnavailable(GitProvider.BITBUCKET).getParams())
                .containsEntry("dependency", "bitbucket");
        assertThat(ApiException.providerUnavailable(GitProvider.GITLAB).getParams())
                .containsEntry("dependency", "gitlab");
        assertThat(ApiException.storageUnavailable().getCode()).isEqualTo(UsersErrorCode.SERVICE_UNAVAILABLE);
        // The public type stays the one the front already maps.
        assertThat(ApiException.storageUnavailable().getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE);
    }

    @Test
    void provider_conflicts_name_the_provider_in_the_message() {
        assertThat(ApiException.providerAlreadyLinked(GitProvider.GITLAB).getMessage())
                .isEqualTo("Ya tenés una cuenta de GitLab vinculada a esta cuenta.");
        assertThat(ApiException.providerAccountTaken(GitProvider.GITLAB).getMessage())
                .isEqualTo("Esa cuenta de GitLab ya está vinculada a otra cuenta.");
        assertThat(ApiException.providerAccountTaken(GitProvider.BITBUCKET).getMessage())
                .contains("Bitbucket");
        assertThat(ApiException.providerAccountTaken(GitProvider.GITHUB).getMessage())
                .contains("GitHub");
    }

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
        assertThat(ex.getParams()).containsEntry("retryAfterSeconds", 900L);
        assertThat(ex.getCode()).isEqualTo(UsersErrorCode.USERS_TOO_MANY_ATTEMPTS);
    }

    @Test
    void a_rate_limit_error_still_sets_the_Retry_After_header() {
        var ex = ApiException.tooManyAttempts(Duration.ofSeconds(900));
        var response = handler.api(ex, new MockHttpServletRequest());

        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("900");
    }

    @Test
    void unsupported_media_type_returns_415_with_unsupported_media_type_problem_type() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        HttpMediaTypeNotSupportedException ex = new HttpMediaTypeNotSupportedException("text/plain is not supported");

        ProblemDetail problem = handler.mediaTypeNotSupported(ex, request);

        assertThat(problem.getStatus()).isEqualTo(415);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.UNSUPPORTED_MEDIA_TYPE);
        assertThat(problem.getType()).isEqualTo(URI.create("https://tpi.utn.frc/errors/unsupported-media-type"));
        assertThat(problem.getTitle()).isEqualTo("Unsupported media type");
        assertThat(problem.getInstance()).isEqualTo(URI.create("/api/users/by-emails"));
        assertThat(problem.getProperties()).containsEntry("code", "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unreadable_body_returns_400_with_validation_problem_type() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/by-emails");
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "Malformed JSON", (HttpInputMessage) null);

        ProblemDetail problem = handler.unreadableBody(ex, request);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(problem.getTitle()).isEqualTo("Invalid request");
        assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(errors(problem)).hasSize(1);
        assertThat(errors(problem).get(0)).containsEntry("field", null)
                .containsEntry("code", "VALIDATION_INVALID_FORMAT");
    }

    @Test
    void method_not_allowed_is_405_with_its_own_code_the_verb_and_the_type_it_always_had() {
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/users/me");

        ResponseEntity<ProblemDetail> response = handler.methodNotSupported(
                new HttpRequestMethodNotSupportedException("PATCH", List.of("GET", "POST")), request);

        assertThat(response.getHeaders().getAllow())
                .containsExactlyInAnyOrder(org.springframework.http.HttpMethod.GET,
                        org.springframework.http.HttpMethod.POST);
        ProblemDetail problem = response.getBody();
        assertThat(problem.getStatus()).isEqualTo(405);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND);
        assertThat(problem.getDetail()).isEqualTo("Method PATCH is not supported on that route.");
        assertThat(problem.getProperties()).containsEntry("code", "METHOD_NOT_ALLOWED")
                .containsEntry("params", Map.of("method", "PATCH"));
    }

    @Test
    void a_missing_route_is_404_route_not_found() {
        ProblemDetail problem = handler.notFound(new org.springframework.web.servlet.resource.NoResourceFoundException(
                org.springframework.http.HttpMethod.GET, "/nope", "nope"), new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
    }

    @Test
    void an_unsatisfiable_accept_is_406_not_acceptable_and_fixes_the_content_type() {
        ResponseEntity<ProblemDetail> response = handler.notAcceptable(
                new HttpMediaTypeNotAcceptableException("no converter"), new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(406);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody().getType()).isEqualTo(ErrorTypes.NOT_ACCEPTABLE);
        assertThat(response.getBody().getProperties()).containsEntry("code", "NOT_ACCEPTABLE");
    }

    @Test
    void a_missing_request_parameter_is_a_400_with_the_parameter_in_errors() {
        ProblemDetail problem = handler.missingParameter(
                new MissingServletRequestParameterException("token", "String"), new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(errors(problem)).hasSize(1);
        assertThat(errors(problem).get(0)).containsEntry("field", "token")
                .containsEntry("code", "VALIDATION_REQUIRED").containsEntry("params", Map.of());
    }

    @Test
    void a_missing_request_header_is_a_400_with_the_header_in_errors() throws Exception {
        MethodParameter parameter = new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("headerTarget", String.class), 0);

        ProblemDetail problem = handler.missingHeader(
                new MissingRequestHeaderException("X-Needed", parameter), new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(errors(problem).get(0)).containsEntry("field", "X-Needed")
                .containsEntry("code", "VALIDATION_REQUIRED");
    }

    @SuppressWarnings("unused")
    private void headerTarget(String needed) { }

    @Test
    void a_constraint_violation_is_a_400_with_one_error_per_violation() {
        ConstraintViolationException ex = new ConstraintViolationException(
                VALIDATOR.validate(new Signup("ok", "secret", "a@b.co", 5, "12345", "this-is-way-too-long")));

        ProblemDetail problem = handler.constraintViolation(ex, new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(errors(problem)).hasSize(1);
        assertThat(errors(problem).get(0)).containsEntry("field", "nickname")
                .containsEntry("code", "VALIDATION_TOO_LONG")
                .containsEntry("params", Map.of("max", 10, "unit", ApiException.UNIT_CHARACTERS));
        assertThat(problem.getProperties().toString()).doesNotContain("this-is-way-too-long");
    }

    @Test
    void an_invalid_transition_is_a_409_with_from_and_to() {
        ProblemDetail problem = handler.transition(
                new InvalidTransitionException(AccountStatus.ACTIVE, AccountStatus.PENDING_COURSE),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.INVALID_TRANSITION);
        assertThat(problem.getDetail()).isEqualTo("Invalid transition: ACTIVE -> PENDING_COURSE");
        assertThat(problem.getProperties()).containsEntry("code", "USERS_INVALID_TRANSITION")
                .containsEntry("params", Map.of("from", "ACTIVE", "to", "PENDING_COURSE"));
    }

    @Test
    void an_entity_invariant_is_a_plain_validation_error() {
        ProblemDetail problem = handler.invalidUserData(new InvalidUserDataException("bad legajo"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
    }

    @Test
    void a_unique_violation_on_the_email_index_is_duplicate_email_and_hides_the_database_message() {
        ProblemDetail problem = handler.integrityViolation(integrity("users.uq_users_active_email"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL);
        assertThat(problem.getProperties()).containsEntry("code", "USERS_DUPLICATE_EMAIL");
        assertThat(problem.getDetail()).isEqualTo("The operation violates a uniqueness constraint.");
        assertThat(problem.getProperties().toString()).doesNotContain("uq_users_active_email");
    }

    @Test
    void a_unique_violation_on_the_legajo_index_is_duplicate_legajo() {
        ProblemDetail problem = handler.integrityViolation(integrity("users.uq_users_legajo"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL);
        assertThat(problem.getProperties()).containsEntry("code", "USERS_DUPLICATE_LEGAJO");
        assertThat(problem.getDetail()).isEqualTo("The operation violates a uniqueness constraint.");
    }

    @Test
    void the_constraint_name_wins_over_the_message_text() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("could not execute statement",
                new org.hibernate.exception.ConstraintViolationException("opaque", new java.sql.SQLException("x"),
                        "users.uq_users_legajo"));

        assertThat(GlobalExceptionHandler.conflictCode(failure)).isEqualTo(UsersErrorCode.USERS_DUPLICATE_LEGAJO);
    }

    @Test
    void the_constraint_name_alone_classifies_the_email_indexes() {
        for (String index : List.of("uq_users_active_email", "uq_users_organization_active_email",
                "uq_users_platform_active_email", "uq_whitelist_active_email",
                "uq_whitelist_organization_active_email", "uq_whitelist_platform_active_email",
                "uq_whitelist_request_pending", "uq_whitelist_requests_organization_pending",
                "uq_whitelist_requests_platform_pending")) {
            DataIntegrityViolationException failure = new DataIntegrityViolationException("opaque",
                    new org.hibernate.exception.ConstraintViolationException("opaque",
                            new java.sql.SQLException("x"), index));

            assertThat(GlobalExceptionHandler.conflictCode(failure)).isEqualTo(UsersErrorCode.USERS_DUPLICATE_EMAIL);
        }
    }

    @Test
    void the_scoped_legajo_indexes_are_reported_as_duplicate_legajo() {
        for (String index : List.of("uq_users_organization_legajo", "uq_users_platform_legajo")) {
            DataIntegrityViolationException failure = new DataIntegrityViolationException("opaque",
                    new org.hibernate.exception.ConstraintViolationException("opaque",
                            new java.sql.SQLException("x"), index));

            assertThat(GlobalExceptionHandler.conflictCode(failure)).isEqualTo(UsersErrorCode.USERS_DUPLICATE_LEGAJO);
        }
    }

    @Test
    void the_message_text_is_only_a_fallback_and_an_unknown_failure_is_a_conflict() {
        assertThat(GlobalExceptionHandler.conflictCode(integrity("users.uq_users_legajo")))
                .isEqualTo(UsersErrorCode.USERS_DUPLICATE_LEGAJO);
        assertThat(GlobalExceptionHandler.conflictCode(new DataIntegrityViolationException("no hint")))
                .isEqualTo(UsersErrorCode.CONFLICT);
        assertThat(GlobalExceptionHandler.conflictCode(new org.hibernate.exception.ConstraintViolationException(
                "no hint", new java.sql.SQLException("x"), null))).isEqualTo(UsersErrorCode.CONFLICT);
    }

    @Test
    void any_other_unique_violation_is_a_plain_conflict() {
        ProblemDetail problem = handler.integrityViolation(integrity("git_links.uq_git_link_active_user_provider"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL);
        assertThat(problem.getProperties()).containsEntry("code", "CONFLICT");
    }

    private static DataIntegrityViolationException integrity(String key) {
        return new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("Duplicate entry 'x' for key '" + key + "'"));
    }

    @Test
    void an_unexpected_exception_is_a_500_without_a_single_internal_detail() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        IllegalStateException failure = new IllegalStateException(
                "jdbc:mysql://db-internal:3306/users failed for com.acme.SecretService");

        ResponseEntity<ProblemDetail> response = handler.unexpected(failure, request);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail problem = response.getBody();
        assertThat(problem.getType()).isEqualTo(ErrorTypes.INTERNAL_ERROR);
        assertThat(problem.getProperties()).containsEntry("code", "INTERNAL_ERROR")
                .containsEntry("params", Map.of()).containsEntry("errors", List.of());
        assertThat(problem.toString()).doesNotContain("jdbc").doesNotContain("SecretService");
        assertThat(problem.getDetail()).isEqualTo("An unexpected error occurred.");
    }

    @Test
    void the_catch_all_keeps_the_status_of_spring_mvc_exceptions() {
        ResponseEntity<ProblemDetail> notFound = handler.unexpected(
                new ErrorResponseException(HttpStatus.NOT_FOUND), new MockHttpServletRequest());
        ResponseEntity<ProblemDetail> unavailable = handler.unexpected(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "database is down at db-internal"),
                new MockHttpServletRequest());
        ResponseEntity<ProblemDetail> unprocessable = handler.unexpected(
                new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT), new MockHttpServletRequest());

        assertThat(notFound.getStatusCode().value()).isEqualTo(404);
        assertThat(notFound.getBody().getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
        assertThat(unavailable.getStatusCode().value()).isEqualTo(503);
        assertThat(unavailable.getBody().getProperties()).containsEntry("code", "SERVICE_UNAVAILABLE");
        assertThat(unavailable.getBody().toString()).doesNotContain("db-internal");
        assertThat(unprocessable.getStatusCode().value()).isEqualTo(422);
        assertThat(unprocessable.getBody().getProperties()).containsEntry("code", "VALIDATION_ERROR");
    }

    @Test
    void a_method_security_denial_is_403_forbidden_for_a_signed_in_caller() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("caller", "n/a", "ROLE_STUDENT"));

        ProblemDetail problem = handler.accessDenied(new AccessDeniedException("denied"),
                new MockHttpServletRequest("GET", "/api/users"));

        assertThat(problem.getStatus()).isEqualTo(403);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED);
        assertThat(problem.getTitle()).isEqualTo("Access denied");
        assertThat(problem.getProperties()).containsEntry("code", "FORBIDDEN");
    }

    @Test
    void a_method_security_denial_without_identity_is_401_not_a_500() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        ProblemDetail problem = handler.accessDenied(new AccessDeniedException("denied"),
                new MockHttpServletRequest("GET", "/api/users"));

        assertThat(problem.getStatus()).isEqualTo(401);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.NOT_AUTHENTICATED);
        assertThat(problem.getProperties()).containsEntry("code", "UNAUTHENTICATED");
    }

    @Test
    void an_authentication_failure_inside_the_controller_is_401() {
        ProblemDetail problem = handler.authentication(new BadCredentialsException("nope"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(401);
        assertThat(problem.getProperties()).containsEntry("code", "UNAUTHENTICATED");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> errors(ProblemDetail problem) {
        return (List<Map<String, Object>>) problem.getProperties().get("errors");
    }
}
