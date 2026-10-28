package ar.edu.utn.frc.tup.p4.authz;

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** Preserves the starter's existing ProblemDetail responses. */
final class ProblemDetailAuthzErrorResponder implements AuthzErrorResponder {
    private final AuthzProblemFactory problems;

    ProblemDetailAuthzErrorResponder(AuthzProblemFactory problems) { this.problems = problems; }

    @Override public ResponseEntity<?> notFound() { return response(problems.notFound()); }

    @Override public ResponseEntity<?> denied() { return response(problems.forbidden()); }

    private ResponseEntity<ProblemDetail> response(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }
}
