package ar.edu.utn.frc.tup.p4.authz;

/** A service token could not be obtained or did not contain a valid expiration. */
public final class ServiceTokenUnavailableException extends RuntimeException {
    public ServiceTokenUnavailableException() { super("Service token unavailable"); }
}
