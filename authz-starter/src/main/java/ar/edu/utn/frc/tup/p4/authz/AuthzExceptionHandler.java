package ar.edu.utn.frc.tup.p4.authz;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class AuthzExceptionHandler {
    private final AuthzErrorResponder errors;

    @Autowired
    public AuthzExceptionHandler(AuthzProblemFactory problems) {
        this(new ProblemDetailAuthzErrorResponder(problems));
    }

    public AuthzExceptionHandler(AuthzErrorResponder errors) { this.errors = errors; }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<?> notFound() { return errors.notFound(); }

    @ExceptionHandler(PermissionDeniedException.class)
    public ResponseEntity<?> forbidden() { return errors.denied(); }
}
