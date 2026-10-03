package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

/**
 * Where a request came from, as far as this service can tell. Built once at the
 * edge (the controller) so the services never see an HTTP type.
 *
 * @param ipAddress the client IP, or {@code null} when unknown
 * @param userAgent the raw {@code User-Agent} header, or {@code null} when absent
 */
public record ClientContext(String ipAddress, String userAgent) {

    /** A caller whose origin is unknown, e.g. a test or an internal call. */
    public static final ClientContext NONE = new ClientContext(null, null);
}
