package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

/**
 * DEC-45c - registry of every supported email and the event type the
 * notifications service listens for.
 *
 * <p>{@code eventType} and the variables each call site fills in are a
 * contract agreed with the notifications service template catalog
 * ({@code app.mailing.templates} in tpi-notifications). Renaming a value or
 * dropping a variable here without updating that catalog silently breaks
 * delivery: the notifications service either can't match the event type or
 * fails to render the template.
 */
public enum EmailType {

    /** 2FA login challenge code. Requires {@code firstNames}, {@code code}. */
    TWO_FACTOR_CODE("EMAIL_2FA"),
    /** Link sent to activate a newly registered account. Requires {@code firstNames}, {@code enlace}. */
    ACCOUNT_ACTIVATION("EMAIL_ACCOUNT_ACTIVATION"),
    /** Link sent to reset a forgotten password. Requires {@code firstNames}, {@code enlace}. */
    RESET_PASSWORD("EMAIL_RESET_PASSWORD"),
    /** Notifies that a whitelist request is pending review. Requires {@code firstNames}, {@code accountStatus}. */
    REQUEST_PENDING("EMAIL_WHITELIST_REQUEST_PENDING"),
    /** Notifies that a whitelisting request was resolved. Requires {@code firstNames}. */
    WHITELISTING_RESOLVED("EMAIL_WHITELIST_REQUEST_RESOLVED"),
    /** Alerts about break-glass access being used. Requires {@code adminId}. */
    BREAKGLASS_ALERT("EMAIL_BREAKGLASS_ALERT"),
    /** Confirms submission of a whitelist request. Requires {@code emailSolicitado}, {@code reason}. */
    WHITELIST_SUBMISSION("EMAIL_WHITELIST_SUBMISSION"),
    /** Notifies the decision made on a whitelist request. Requires {@code firstNames}, {@code emailSolicitado}, {@code resultado}. */
    WHITELIST_DECISION("EMAIL_WHITELIST_DECISION");

    /** Outbox event type recorded when this e-mail is requested. */
    private final String outboxEventType;

    EmailType(String eventType) {
        this.outboxEventType = eventType;
    }

    /**
     * @return the outbox event type recorded when this e-mail is requested
     */
    public String eventType() {
        return outboxEventType;
    }
}
