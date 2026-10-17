package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

/** The contract from section 06 of the gateway manifesto. Do not invent new names. */
public final class IdentityHeaders {
    /** Header containing the authenticated principal type. */
    public static final String PRINCIPAL_TYPE = "X-Principal-Type";

    /** Header containing the authenticated user identifier. */
    public static final String USER_ID        = "X-User-Id";

    /** Header containing the authenticated user's roles. */
    public static final String USER_ROLES     = "X-User-Roles";

    /** Header containing the gateway-validated organization context, when present. */
    public static final String ORGANIZATION_ID = "X-Organization-Id";

    /** Header containing the gateway-validated actor for an attributed service call. */
    public static final String DELEGATED_USER = "X-Delegated-User";

    /** Header containing the validated user session identifier. */
    public static final String SESSION_ID     = "X-Session-Id";

    /** Header containing the authenticated service identifier. */
    public static final String SERVICE_ID     = "X-Service-Id";

    /** Header containing the authenticated service's scopes. */
    public static final String SERVICE_SCOPES = "X-Service-Scopes";

    /** Header containing the request correlation identifier. */
    public static final String REQUEST_ID     = "X-Request-Id";

    private IdentityHeaders() { }
}
