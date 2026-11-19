package ar.edu.utn.frc.tup.p4.authz;

/** Also throw for a missing row so missing and inaccessible resources have exactly the same response. */
public final class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException() { super("Resource not found"); }
}
