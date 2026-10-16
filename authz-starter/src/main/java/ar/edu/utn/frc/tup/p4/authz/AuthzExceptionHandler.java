package ar.edu.utn.frc.tup.p4.authz;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class AuthzExceptionHandler {
    private final AuthzProblemFactory problems;
    public AuthzExceptionHandler(AuthzProblemFactory problems) { this.problems = problems; }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> notFound() { return response(problems.notFound()); }

    @ExceptionHandler(PermissionDeniedException.class)
    public ResponseEntity<ProblemDetail> forbidden() { return response(problems.forbidden()); }

    private ResponseEntity<ProblemDetail> response(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }
}
