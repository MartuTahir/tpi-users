package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

/**
 * Where a request came from, as far as this service can tell. Built once at the
 * edge (the controller) so the services never see an HTTP type.
 *
 * @param ipAddress the client IP, or {@code null} when unknown
 * @param userAgent the raw {@code User-Agent} header, or {@code null} when absent
 * @param deviceId the browser's device id: the one it sent, or a new one minted for
 *                 this request; {@code null} when the caller has no browser
 */
@SuppressWarnings("PMD.CommentSize")
public record ClientContext(String ipAddress, String userAgent, String deviceId) {

    /** A caller whose origin is unknown, e.g. a test or an internal call. */
    public static final ClientContext NONE = new ClientContext(null, null);

    /**
     * A caller that has no device id (tests and internal calls).
     *
     * @param ip the client IP, or {@code null} when unknown
     * @param agent the raw {@code User-Agent} header, or {@code null} when absent
     */
    public ClientContext(String ip, String agent) {
        this(ip, agent, null);
    }
}
