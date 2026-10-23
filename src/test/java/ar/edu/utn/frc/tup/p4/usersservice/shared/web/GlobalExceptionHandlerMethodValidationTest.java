package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A failed {@code @Validated} controller parameter becomes a 400 whose errors use the names
 * the client sent: for a bean argument the wire names of its fields (annotated, inherited, nested
 * records, and the position kept on an indexed one); for a plain parameter, the parameter name.
 */
class GlobalExceptionHandlerMethodValidationTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T15:04:05.678Z"), ZoneOffset.UTC);

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(CLOCK);

    static class Base {
        @JsonProperty("inherited_name")
        String inheritedName;
    }

    static class Request extends Base {
        @JsonProperty("wire_name")
        String wireName;
        String plain;
        Child child;
        @JsonProperty("tag_list")
        List<String> tags;
    }

    record Child(@JsonProperty("inner_value") String innerValue) { }

    private static FieldError rejected(String field, String constraint) {
        return new FieldError("request", field, null, false, new String[] {constraint}, null, "must not be blank");
    }

    private ProblemDetail handle(ParameterValidationResult... results) {
        MethodValidationResult validation = mock(MethodValidationResult.class);
        when(validation.getParameterValidationResults()).thenReturn(List.of(results));
        return handler.methodValidation(new HandlerMethodValidationException(validation),
                new MockHttpServletRequest());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> errors(ProblemDetail problem) {
        return (List<Map<String, Object>>) problem.getProperties().get("errors");
    }

    private static ParameterErrors beanErrors(Object target, FieldError... errors) {
        ParameterErrors result = mock(ParameterErrors.class);
        when(result.getArgument()).thenReturn(target);
        when(result.getFieldErrors()).thenReturn(List.of(errors));
        return result;
    }

    @Test
    void aBeanArgumentReportsItsFieldsByTheNamesOnTheWire() {
        ProblemDetail problem = handle(beanErrors(new Request(),
                rejected("wireName", "NotBlank"),
                rejected("inheritedName", "NotBlank"),
                rejected("plain", "NotBlank"),
                rejected("child.innerValue", "NotBlank"),
                rejected("tags[1]", "NotBlank"),
                rejected("nowhere", "NotBlank")));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(problem.getDetail()).isEqualTo("The request parameters are not valid.");
        assertThat(errors(problem)).extracting(e -> e.get("field")).containsExactly(
                "wire_name", "inherited_name", "plain", "child.inner_value", "tag_list[1]", "nowhere");
        assertThat(errors(problem)).extracting(e -> e.get("code")).containsOnly("VALIDATION_REQUIRED");
    }

    @Test
    void aBeanArgumentWithoutATargetKeepsTheFieldPathItWasGiven() {
        ProblemDetail problem = handle(beanErrors(null, rejected("some.path", "NotBlank")));

        assertThat(errors(problem)).extracting(e -> e.get("field")).containsExactly("some.path");
    }

    @Test
    void aPlainParameterIsReportedByItsName() {
        MethodParameter parameter = mock(MethodParameter.class);
        when(parameter.getParameterName()).thenReturn("size");
        ParameterValidationResult result = mock(ParameterValidationResult.class);
        when(result.getMethodParameter()).thenReturn(parameter);
        when(result.getResolvableErrors()).thenReturn(List.of(
                new DefaultMessageSourceResolvable(new String[] {"jakarta.validation.constraints.Min", "Min"},
                        "must be at least 1")));

        ProblemDetail problem = handle(result);

        assertThat(errors(problem)).hasSize(1);
        assertThat(errors(problem).get(0)).containsEntry("field", "size");
        assertThat(errors(problem).get(0).get("code")).isEqualTo("VALIDATION_OUT_OF_RANGE");
    }

    @Test
    void severalFailedParametersAreAllReported() {
        MethodParameter parameter = mock(MethodParameter.class);
        when(parameter.getParameterName()).thenReturn("page");
        ParameterValidationResult plain = mock(ParameterValidationResult.class);
        when(plain.getMethodParameter()).thenReturn(parameter);
        when(plain.getResolvableErrors()).thenReturn(List.of(
                new DefaultMessageSourceResolvable(new String[] {"Min"}, "must be at least 0")));

        ProblemDetail problem = handle(beanErrors(new Request(), rejected("wireName", "NotBlank")), plain);

        assertThat(errors(problem)).extracting(e -> e.get("field")).containsExactly("wire_name", "page");
    }

    @Test
    void aFailureWithNoParametersIsStillABadRequest() {
        ProblemDetail problem = handle();

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(errors(problem)).isEmpty();
    }
}
