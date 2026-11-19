package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidTransitionException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One single place. Never try/catch scattered across the controllers.
 *
 * <p>Every body is RFC 9457 plus the common contract of issue #159:
 * {@code code}, {@code params}, {@code errors} and {@code timestamp}.
 */
// Same dispatch table as the spec lists it: one handler per exception family.
@SuppressWarnings("PMD.GodClass")
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** Logger for integrity violations (never expose DB detail to clients). */
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Shared title for every 400 mapped to {@link ErrorTypes#VALIDATION}. */
    private static final String TITLE_INVALID_REQUEST = "Invalid request";

    /** Shared title for every 409 raised by the database. */
    private static final String TITLE_CONFLICT = "Conflict";

    /** Detail of a 403, whoever produces it. */
    private static final String DETAIL_ACCESS_DENIED = "You do not have permission for this operation.";

    /** Detail of a 401, whoever produces it. */
    private static final String DETAIL_NOT_AUTHENTICATED = "The request does not contain validated identity headers.";

    /** Detail of any 5xx: it must never carry internal information. */
    private static final String DETAIL_UNEXPECTED = "An unexpected error occurred.";

    /** Detail of a 400 that lists the failing parameters in {@code errors}. */
    private static final String DETAIL_BAD_PARAMETERS = "The request parameters are not valid.";

    /** How many nested causes are inspected to tell which index failed. */
    private static final int MAX_CAUSE_DEPTH = 10;

    /** Unique indexes on an e-mail address, as the database reports them. */
    private static final Set<String> EMAIL_INDEXES = Set.of(
            "uq_users_active_email", "uq_users_organization_active_email", "uq_users_platform_active_email",
            "uq_whitelist_active_email", "uq_whitelist_organization_active_email",
            "uq_whitelist_platform_active_email", "uq_whitelist_request_pending",
            "uq_whitelist_requests_organization_pending", "uq_whitelist_requests_platform_pending");

    /** Unique indexes on the legajo, as the database reports them. */
    private static final Set<String> LEGAJO_INDEXES = Set.of(
            "uq_users_legajo", "uq_users_organization_legajo", "uq_users_platform_legajo");

    /** Code of a Spring MVC exception, by the status it carries. */
    private static final Map<Integer, UsersErrorCode> CODE_BY_STATUS = Map.ofEntries(
            Map.entry(HttpStatus.UNAUTHORIZED.value(), UsersErrorCode.UNAUTHENTICATED),
            Map.entry(HttpStatus.FORBIDDEN.value(), UsersErrorCode.FORBIDDEN),
            Map.entry(HttpStatus.NOT_FOUND.value(), UsersErrorCode.ROUTE_NOT_FOUND),
            Map.entry(HttpStatus.METHOD_NOT_ALLOWED.value(), UsersErrorCode.METHOD_NOT_ALLOWED),
            Map.entry(HttpStatus.NOT_ACCEPTABLE.value(), UsersErrorCode.NOT_ACCEPTABLE),
            Map.entry(HttpStatus.CONFLICT.value(), UsersErrorCode.CONFLICT),
            Map.entry(HttpStatus.PAYLOAD_TOO_LARGE.value(), UsersErrorCode.PAYLOAD_TOO_LARGE),
            Map.entry(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), UsersErrorCode.UNSUPPORTED_MEDIA_TYPE),
            Map.entry(HttpStatus.BAD_GATEWAY.value(), UsersErrorCode.BAD_GATEWAY),
            Map.entry(HttpStatus.SERVICE_UNAVAILABLE.value(), UsersErrorCode.SERVICE_UNAVAILABLE));

    /** Tells an anonymous principal from a real one. */
    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    /** Source of the {@code timestamp} property. */
    private final Clock clock;

    /**
     * @param utcClock source of the {@code timestamp} property
     */
    public GlobalExceptionHandler(Clock utcClock) {
        this.clock = utcClock;
    }

    /**
     * Maps an {@link ApiException} to a problem response, including Retry-After.
     * Subclasses that override must keep extras and Retry-After wiring intact.
     *
     * @param ex the API exception to map
     * @param req the current HTTP request
     * @return the problem response with the exception status
     */
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException ex, HttpServletRequest req) {
        ProblemDetail pd = base(ex.getStatus().value(), ex.getType(), ex.getTitle(), ex.getMessage(), req);
        ex.getExtras().forEach(pd::setProperty);
        contract(pd, ex.getCode(), ex.getParams(), ex.getErrors());

        HttpHeaders headers = new HttpHeaders();
        Object retry = ex.getExtras().get("retry_after_seconds");
        if (retry != null) {
            headers.add(HttpHeaders.RETRY_AFTER, String.valueOf(retry));
        }

        return ResponseEntity.status(ex.getStatus()).headers(headers).body(pd);
    }

    /**
     * Maps an invalid account-status transition to HTTP 409.
     * Subclasses that override must keep the conflict status and type.
     *
     * @param ex the invalid transition
     * @param req the current HTTP request
     * @return a problem detail with status 409
     */
    @ExceptionHandler(InvalidTransitionException.class)
    ProblemDetail transition(InvalidTransitionException ex, HttpServletRequest req) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", String.valueOf(ex.getFromStatus()));
        params.put("to", String.valueOf(ex.getToStatus()));
        return problem(UsersErrorCode.USERS_INVALID_TRANSITION, "Invalid transition", ex.getMessage(), req, params);
    }

    /**
     * Maps a domain invariant violated on the entity itself (DEC-21) to 400.
     * Subclasses that override must keep the validation type and status.
     *
     * @param ex the invariant violation
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(InvalidUserDataException.class)
    ProblemDetail invalidUserData(InvalidUserDataException ex, HttpServletRequest req) {
        UsersErrorCode code = ex.getErrorCode();
        List<Map<String, Object>> errors = ex.getField() == null ? List.of()
                : List.of(ValidationErrors.item(ex.getField(), ex.getFieldCode(), ex.getFieldParams()));
        ProblemDetail pd = base(code.defaultStatus().value(), code.type(), TITLE_INVALID_REQUEST, ex.getMessage(), req);
        return contract(pd, code, ex.getParams(), errors);
    }

    /**
     * Maps Bean Validation failures to HTTP 400, one {@code errors[]} item per field.
     * Subclasses that override must keep field errors in the detail string.
     *
     * @param ex the validation failure
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail validation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        Object target = ex.getBindingResult().getTarget();
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            String field = wireFieldPath(target, fieldError.getField());
            messages.add(field + ": " + fieldError.getDefaultMessage());
            errors.add(fieldItem(field, fieldError));
        }
        return invalidRequest(String.join("; ", messages), errors, req);
    }

    /**
     * Maps a failed {@code @Validated} controller parameter to HTTP 400.
     *
     * @param ex the method-validation failure
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail methodValidation(HandlerMethodValidationException ex, HttpServletRequest req) {
        List<Map<String, Object>> errors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            if (result instanceof ParameterErrors beanErrors) {
                Object target = beanErrors.getArgument();
                for (FieldError fieldError : beanErrors.getFieldErrors()) {
                    errors.add(fieldItem(wireFieldPath(target, fieldError.getField()), fieldError));
                }
            } else {
                String name = result.getMethodParameter().getParameterName();
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    errors.add(fieldItem(name, error));
                }
            }
        }
        return invalidRequest(DETAIL_BAD_PARAMETERS, errors, req);
    }

    /**
     * Maps a constraint violated outside the web binding (for example a
     * {@code @Validated} bean) to HTTP 400.
     *
     * @param ex the constraint violations
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail constraintViolation(ConstraintViolationException ex, HttpServletRequest req) {
        List<Map<String, Object>> errors = new ArrayList<>();
        for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            errors.add(violationItem(leaf(violation.getPropertyPath()), violation));
        }
        return invalidRequest(DETAIL_BAD_PARAMETERS, errors, req);
    }

    /**
     * Maps a missing query/form parameter to HTTP 400.
     *
     * @param ex the missing-parameter exception
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    ProblemDetail missingParameter(MissingServletRequestParameterException ex, HttpServletRequest req) {
        return invalidRequest("Required parameter '" + ex.getParameterName() + "' is missing.",
                List.of(ValidationErrors.item(ex.getParameterName(), UsersErrorCode.VALIDATION_REQUIRED, Map.of())),
                req);
    }

    /**
     * Maps a missing request header to HTTP 400.
     *
     * @param ex the missing-header exception
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    ProblemDetail missingHeader(MissingRequestHeaderException ex, HttpServletRequest req) {
        return invalidRequest("Required header '" + ex.getHeaderName() + "' is missing.",
                List.of(ValidationErrors.item(ex.getHeaderName(), UsersErrorCode.VALIDATION_REQUIRED, Map.of())),
                req);
    }

    private String wireFieldPath(Object target, String fieldPath) {
        if (target == null) {
            return fieldPath;
        }
        String[] segments = fieldPath.split("\\.");
        List<String> wireSegments = new ArrayList<>(segments.length);
        Class<?> currentType = target.getClass();
        for (String segment : segments) {
            ResolvedField resolved = resolveField(currentType, segment);
            wireSegments.add(resolved.wireName());
            if (resolved.nestedType() != null) {
                currentType = resolved.nestedType();
            }
        }
        return String.join(".", wireSegments);
    }

    private ResolvedField resolveField(Class<?> type, String segment) {
        int indexStart = segment.indexOf('[');
        String propertyName = indexStart < 0 ? segment : segment.substring(0, indexStart);
        String suffix = indexStart < 0 ? "" : segment.substring(indexStart);
        Field field = findField(type, propertyName);
        RecordComponent component = findRecordComponent(type, propertyName);
        JsonProperty annotation = field == null ? null : field.getAnnotation(JsonProperty.class);
        if (annotation == null && component != null) {
            annotation = component.getAnnotation(JsonProperty.class);
        }
        Class<?> nestedType = field == null ? null : field.getType();
        if (component != null) {
            nestedType = component.getType();
        }
        String wireName = annotation == null || annotation.value().isBlank()
                ? propertyName : annotation.value();
        return new ResolvedField(wireName + suffix, nestedType);
    }

    private RecordComponent findRecordComponent(Class<?> type, String propertyName) {
        if (!type.isRecord()) {
            return null;
        }
        for (RecordComponent component : type.getRecordComponents()) {
            if (component.getName().equals(propertyName)) {
                return component;
            }
        }
        return null;
    }

    private Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // Continue through the class hierarchy for inherited request properties.
            }
        }
        return null;
    }

    private record ResolvedField(String wireName, Class<?> nestedType) { }

    /**
     * Maps missing routes to 404 (not 401 via /error).
     *
     * @param ex the not-found exception
     * @param req the current HTTP request
     * @return a problem detail with status 404
     */
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    ProblemDetail notFound(Exception ex, HttpServletRequest req) {
        return problem(UsersErrorCode.ROUTE_NOT_FOUND, "Route not found",
                "The requested route does not exist.", req, Map.of());
    }

    /**
     * Maps an unsupported HTTP verb to 405 with the legacy type, keeping Allow.
     *
     * @param ex the method-not-supported exception
     * @param req the current HTTP request
     * @return a problem response with status 405
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> methodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                     HttpServletRequest req) {
        ProblemDetail pd = problem(UsersErrorCode.METHOD_NOT_ALLOWED, "Method not supported",
                "Method " + ex.getMethod() + " is not supported on that route.", req,
                Map.of("method", String.valueOf(ex.getMethod())));
        return ResponseEntity.status(pd.getStatus()).headers(ex.getHeaders()).body(pd);
    }

    /**
     * Maps an unsupported request Content-Type to 415.
     *
     * @param ex the unsupported media-type exception
     * @param req the current HTTP request
     * @return a problem detail with status 415
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ProblemDetail mediaTypeNotSupported(HttpMediaTypeNotSupportedException ex, HttpServletRequest req) {
        return problem(UsersErrorCode.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type",
                "The request Content-Type is not supported.", req, Map.of());
    }

    /**
     * Maps an {@code Accept} nobody can satisfy to 406. The content type is
     * fixed, or the same header would make writing the error fail too.
     *
     * @param ex the not-acceptable exception
     * @param req the current HTTP request
     * @return a problem response with status 406
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<ProblemDetail> notAcceptable(HttpMediaTypeNotAcceptableException ex, HttpServletRequest req) {
        ProblemDetail pd = problem(UsersErrorCode.NOT_ACCEPTABLE, "Not acceptable",
                "The requested representation is not available.", req, Map.of());
        return ResponseEntity.status(pd.getStatus()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    /**
     * Maps a path/query type mismatch to 400.
     *
     * @param ex the type-mismatch exception
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail typeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest req) {
        return invalidRequest("Parameter '" + ex.getName() + "' does not have the expected format.",
                List.of(ValidationErrors.item(ex.getName(), UsersErrorCode.VALIDATION_INVALID_FORMAT, Map.of())),
                req);
    }

    /**
     * Maps an unreadable body to 400 without leaking parser internals,
     * or to 413 when the body size cap cut it.
     *
     * @param ex the unreadable-body exception
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(HttpMessageNotReadableException ex, HttpServletRequest req) {
        // A chunked body past the cap fails inside the converter,
        // so the filter never sees it.
        RequestBodyLimitFilter.BodyLimitExceededException exceeded =
                RequestBodyLimitFilter.bodyLimitCause(ex);
        if (exceeded != null) {
            return problem(UsersErrorCode.PAYLOAD_TOO_LARGE, TITLE_INVALID_REQUEST,
                    "The request body exceeds the maximum allowed size.", req,
                    Map.of("max", exceeded.cap()));
        }
        return invalidRequest("The request body is not valid JSON.",
                List.of(ValidationErrors.item(null, UsersErrorCode.VALIDATION_INVALID_FORMAT, Map.of())), req);
    }

    /**
     * Maps a uniqueness violation to 409: the code names the index, the type
     * stays {@code duplicate-email}. Overrides must not expose database messages.
     *
     * @param ex the integrity violation
     * @param req the current HTTP request
     * @return a problem detail with status 409
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail integrityViolation(DataIntegrityViolationException ex, HttpServletRequest req) {
        // The database message is not exposed: it can leak index and column names.
        LOG.warn("Integrity violation on {}", req.getRequestURI(), ex);
        ProblemDetail pd = problem(conflictCode(ex), TITLE_CONFLICT,
                "The operation violates a uniqueness constraint.", req, Map.of());
        // Strictly additive: clients that branch on type keep seeing the legacy one.
        pd.setType(ErrorTypes.DUPLICATE_EMAIL);
        return pd;
    }

    /**
     * Maps a method-security denial to 403. The advice sees it before the
     * security filter, so without this the catch-all would answer 500.
     *
     * @param ex the denial
     * @param req the current HTTP request
     * @return a problem detail with status 403, or 401 when nobody is signed in
     */
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail accessDenied(AccessDeniedException ex, HttpServletRequest req) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || trustResolver.isAnonymous(authentication)) {
            return unauthenticated(req);
        }
        return problem(UsersErrorCode.FORBIDDEN, "Access denied", DETAIL_ACCESS_DENIED, req, Map.of());
    }

    /**
     * Maps an authentication failure raised inside the controller call to 401.
     *
     * @param ex the authentication failure
     * @param req the current HTTP request
     * @return a problem detail with status 401
     */
    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail authentication(AuthenticationException ex, HttpServletRequest req) {
        return unauthenticated(req);
    }

    /**
     * Last resort: anything unforeseen is a 500 with no internal information.
     * Spring MVC's own exceptions keep the status they carry.
     *
     * @param ex the unexpected failure
     * @param req the current HTTP request
     * @return a problem response, 500 unless the exception carries its own status
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest req) {
        if (ex instanceof ErrorResponse errorResponse) {
            return springError(errorResponse, req);
        }
        LOG.error("Unexpected error on {} {}", req.getMethod(), req.getRequestURI(), ex);
        ProblemDetail pd = problem(UsersErrorCode.INTERNAL_ERROR, "Internal error", DETAIL_UNEXPECTED, req, Map.of());
        return ResponseEntity.status(pd.getStatus()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    private ResponseEntity<ProblemDetail> springError(ErrorResponse error, HttpServletRequest req) {
        int status = error.getStatusCode().value();
        UsersErrorCode code = codeFor(status);
        HttpStatus known = HttpStatus.resolve(status);
        String title = known == null ? "Error" : known.getReasonPhrase();
        boolean serverSide = status >= HttpStatus.INTERNAL_SERVER_ERROR.value();
        if (serverSide) {
            LOG.error("Server error {} on {} {}", status, req.getMethod(), req.getRequestURI());
        }
        String detail = serverSide ? DETAIL_UNEXPECTED : "The request could not be processed.";
        ProblemDetail pd = contract(base(status, code.type(), title, detail, req), code, Map.of(), List.of());
        return ResponseEntity.status(status).headers(error.getHeaders())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    private static UsersErrorCode codeFor(int status) {
        UsersErrorCode known = CODE_BY_STATUS.get(status);
        if (known != null) {
            return known;
        }
        return status >= HttpStatus.INTERNAL_SERVER_ERROR.value()
                ? UsersErrorCode.INTERNAL_ERROR : UsersErrorCode.VALIDATION_ERROR;
    }

    /**
     * Tells which unique index failed: the constraint name the persistence
     * layer exposes first, the message text of the cause chain as a fallback.
     *
     * @param failure the integrity violation
     * @return the code of the violated index, or CONFLICT when unknown
     */
    static UsersErrorCode conflictCode(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException violation) {
                UsersErrorCode byName = codeOfIndex(violation.getConstraintName());
                if (byName != null) {
                    return byName;
                }
            }
            if (current.getMessage() != null) {
                messages.append(current.getMessage()).append(' ');
            }
            current = current.getCause();
        }
        UsersErrorCode byMessage = codeOfIndex(messages.toString());
        return byMessage == null ? UsersErrorCode.CONFLICT : byMessage;
    }

    private static UsersErrorCode codeOfIndex(String text) {
        if (text == null) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (EMAIL_INDEXES.stream().anyMatch(lower::contains)) {
            return UsersErrorCode.USERS_DUPLICATE_EMAIL;
        }
        return LEGAJO_INDEXES.stream().anyMatch(lower::contains) ? UsersErrorCode.USERS_DUPLICATE_LEGAJO : null;
    }

    private static String leaf(Path path) {
        String last = null;
        for (Path.Node node : path) {
            last = node.getName();
        }
        return last;
    }

    private static Map<String, Object> violationItem(String field, ConstraintViolation<?> violation) {
        return ValidationErrors.fromConstraint(field,
                violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName(),
                violation.getConstraintDescriptor().getAttributes(), violation.getInvalidValue());
    }

    private static Map<String, Object> fieldItem(String field, MessageSourceResolvable error) {
        if (error instanceof ObjectError objectError && objectError.contains(ConstraintViolation.class)) {
            return violationItem(field, objectError.unwrap(ConstraintViolation.class));
        }
        String[] codes = error.getCodes();
        String constraint = codes == null || codes.length == 0 ? null : codes[codes.length - 1];
        Object rejected = error instanceof FieldError fieldError ? fieldError.getRejectedValue() : null;
        return ValidationErrors.fromConstraint(field, constraint, Map.of(), rejected);
    }

    private ProblemDetail unauthenticated(HttpServletRequest req) {
        return problem(UsersErrorCode.UNAUTHENTICATED, "Not authenticated", DETAIL_NOT_AUTHENTICATED, req, Map.of());
    }

    private ProblemDetail invalidRequest(String detail, List<Map<String, Object>> errors, HttpServletRequest req) {
        ProblemDetail pd = problem(UsersErrorCode.VALIDATION_ERROR, TITLE_INVALID_REQUEST, detail, req, Map.of());
        pd.setProperty("errors", errors);
        return pd;
    }

    private ProblemDetail problem(UsersErrorCode code, String title, String detail, HttpServletRequest req,
                                  Map<String, Object> params) {
        ProblemDetail pd = base(code.defaultStatus().value(), code.type(), title, detail, req);
        return contract(pd, code, params, List.of());
    }

    // Adds the properties every error carries on top of RFC 9457.
    private ProblemDetail contract(ProblemDetail pd, UsersErrorCode code, Map<String, Object> params,
                                   List<Map<String, Object>> errors) {
        pd.setProperty("code", code.name());
        pd.setProperty("params", params);
        pd.setProperty("errors", errors);
        pd.setProperty("timestamp", ProblemJsonWriter.timestamp(clock));
        return pd;
    }

    private ProblemDetail base(int status, URI type, String title, String detail, HttpServletRequest req) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatusCode.valueOf(status), detail);
        pd.setType(type);
        pd.setTitle(title);
        pd.setInstance(URI.create(req.getRequestURI()));
        String requestId = req.getHeader("X-Request-Id");
        if (requestId != null) {
            pd.setProperty("request_id", requestId);
        }
        return pd;
    }
}
