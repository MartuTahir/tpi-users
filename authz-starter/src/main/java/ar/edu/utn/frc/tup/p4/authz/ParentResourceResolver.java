package ar.edu.utn.frc.tup.p4.authz;

/** Loads a parent using references on a persisted child row, never ids supplied in the request. */
@FunctionalInterface
public interface ParentResourceResolver<R, P> {
    P parentFrom(R persistedResource);
}
