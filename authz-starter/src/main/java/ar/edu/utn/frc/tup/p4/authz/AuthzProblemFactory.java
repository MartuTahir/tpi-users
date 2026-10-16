package ar.edu.utn.frc.tup.p4.authz;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Override as a bean when a host already has a generic not-found problem contract. */
public class AuthzProblemFactory {
    public ProblemDetail notFound() {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No encontramos lo que buscabas");
        problem.setTitle("Recurso no encontrado");
        problem.setType(URI.create("https://tpi.utn.frc/errors/route-not-found"));
        return problem;
    }
    public ProblemDetail forbidden() {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "No tenés permiso para esta acción");
        problem.setTitle("Acceso denegado");
        problem.setType(URI.create("https://tpi.utn.frc/errors/access-denied"));
        return problem;
    }
}
