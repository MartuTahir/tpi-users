package ar.edu.utn.frc.tup.p4.authz;

import org.springframework.http.ResponseEntity;

/** Provides the host's HTTP responses for authorization starter errors. */
public interface AuthzErrorResponder {
    /** Returns the response for a missing resource. */
    ResponseEntity<?> notFound();

    /** Returns the response for a permission denial. */
    ResponseEntity<?> denied();
}
