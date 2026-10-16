package ar.edu.utn.frc.tup.p4.authz;

/** A definitive upstream denial must never fall back to previously cached permissions. */
public final class PermissionSourceRejectedException extends RuntimeException {
    public PermissionSourceRejectedException() { super("Permission source rejected lookup"); }
}
