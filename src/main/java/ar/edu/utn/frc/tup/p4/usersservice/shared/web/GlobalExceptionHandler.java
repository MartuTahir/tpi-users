package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidTransitionException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InvalidUserDataException;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** One single place. Never try/catch scattered across the controllers. */
// Stateless bean: nothing to inject.
@SuppressWarnings("PMD.AtLeastOneConstructor")
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** Logger for integrity violations (never expose DB detail to clients). */
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** HTTP 400 Bad Request. */
    private static final int HTTP_BAD_REQUEST = 400;

    /** HTTP 404 Not Found. */
    private static final int HTTP_NOT_FOUND = 404;

    /** HTTP 405 Method Not Allowed. */
    private static final int HTTP_METHOD_NOT_ALLOWED = 405;

    /** HTTP 409 Conflict. */
    private static final int HTTP_CONFLICT = 409;

    /** HTTP 415 Unsupported Media Type. */
    private static final int HTTP_UNSUPPORTED_MEDIA_TYPE = 415;

    /** Shared title for every 400 mapped to {@link ErrorTypes#VALIDATION}. */
    private static final String TITLE_INVALID_REQUEST = "Invalid request";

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
        return base(HTTP_CONFLICT, ErrorTypes.INVALID_TRANSITION, "Invalid transition", ex.getMessage(), req);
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
        return base(HTTP_BAD_REQUEST, ErrorTypes.VALIDATION, TITLE_INVALID_REQUEST, ex.getMessage(), req);
    }

    /**
     * Maps Bean Validation failures to HTTP 400.
     * Subclasses that override must keep field errors in the detail string.
     *
     * @param ex the validation failure
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail validation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> wireFieldPath(ex.getBindingResult().getTarget(), f.getField())
                        + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return base(HTTP_BAD_REQUEST, ErrorTypes.VALIDATION, TITLE_INVALID_REQUEST, detail, req);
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
        return base(HTTP_NOT_FOUND, ErrorTypes.ROUTE_NOT_FOUND, "Route not found",
                "The requested route does not exist.", req);
    }

    /**
     * Maps an unsupported HTTP verb to 405.
     *
     * @param ex the method-not-supported exception
     * @param req the current HTTP request
     * @return a problem detail with status 405
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ProblemDetail methodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        return base(HTTP_METHOD_NOT_ALLOWED, ErrorTypes.ROUTE_NOT_FOUND, "Method not supported",
                "Method " + ex.getMethod() + " is not supported on that route.", req);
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
        return base(HTTP_UNSUPPORTED_MEDIA_TYPE, ErrorTypes.UNSUPPORTED_MEDIA_TYPE,
                "Unsupported media type", "The request Content-Type is not supported.", req);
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
        return base(HTTP_BAD_REQUEST, ErrorTypes.VALIDATION, TITLE_INVALID_REQUEST,
                "Parameter '" + ex.getName() + "' does not have the expected format.", req);
    }

    /**
     * Maps an unreadable body to 400 without leaking parser internals.
     *
     * @param ex the unreadable-body exception
     * @param req the current HTTP request
     * @return a problem detail with status 400
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(HttpMessageNotReadableException ex, HttpServletRequest req) {
        return base(HTTP_BAD_REQUEST, ErrorTypes.VALIDATION, TITLE_INVALID_REQUEST,
                "The request body is not valid JSON.", req);
    }

    /**
     * Maps a uniqueness constraint violation to HTTP 409.
     * Subclasses that override must not expose the database message to clients.
     *
     * @param ex the integrity violation
     * @param req the current HTTP request
     * @return a problem detail with status 409
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail integrityViolation(DataIntegrityViolationException ex, HttpServletRequest req) {
        // The database message is not exposed: it can leak index and column names.
        LOG.warn("Integrity violation on {}", req.getRequestURI(), ex);
        return base(HTTP_CONFLICT, ErrorTypes.DUPLICATE_EMAIL, "Conflict",
                "The operation violates a uniqueness constraint.", req);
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
