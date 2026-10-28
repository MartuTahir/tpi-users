package ar.edu.utn.frc.tup.p4.authz;

public final class PermissionDeniedException extends RuntimeException {
    public PermissionDeniedException() { super("Permission denied"); }
}
