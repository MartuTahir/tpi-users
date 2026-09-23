package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

/**
 * DEC-45c - registry of every supported email and its event metadata.
 */
public enum EmailType {

    /** 2FA login challenge code. */
    TWO_FACTOR_CODE(
            "code-2fa.html",
            "email.2fa.subject",
            "TWO-FACTOR-EMAIL-PREPARED"),
    /** Link sent to activate a newly registered account. */
    ACCOUNT_ACTIVATION(
            "account-activation.html",
            "email.activation.subject",
            "ACCOUNT-ACTIVATION-EMAIL-PREPARED"),
    /** Link sent to reset a forgotten password. */
    RESET_PASSWORD(
            "reset-password.html",
            "email.reset.subject",
            "PASSWORD-RESET-EMAIL-PREPARED"),
    /** Notifies that a whitelist request is pending review. */
    REQUEST_PENDING(
            "whitelist-request-pending.html",
            "email.request.subject",
            "REQUEST-PENDING-EMAIL-PREPARED"),
    /** Notifies that a whitelisting request was resolved. */
    WHITELISTING_RESOLVED(
            "whitelist-request-resolved.html",
            "email.whitelisting.subject",
            "ENABLING-RESOLVED-EMAIL-PREPARED"),
    /** Alerts about break-glass access being used. */
    BREAKGLASS_ALERT(
            "breakglass-alert.html",
            "email.breakglass.subject",
            "BREAKGLASS-ALERT-EMAIL-PREPARED"),
    /** Confirms submission of a whitelist request. */
    WHITELIST_SUBMISSION(
            "whitelist-submission.html",
            "email.wl.request.subject",
            "WHITELIST-SUBMISSION-EMAIL-PREPARED"),
    /** Notifies the decision made on a whitelist request. */
    WHITELIST_DECISION(
            "whitelist-decision.html",
            "email.wl.resolved.subject",
            "WHITELIST-DECISION-EMAIL-PREPARED");

    /** HTML template file used to render this email type. */
    private final String templateFile;
    /** Message key of the localized e-mail subject. */
    private final String subjectMessageKey;
    /** Outbox event type recorded when this e-mail is prepared. */
    private final String outboxEventType;

    EmailType(String template, String subjectKey, String eventType) {
        this.templateFile = template;
        this.subjectMessageKey = subjectKey;
        this.outboxEventType = eventType;
    }

    /**
     * @return the HTML template file used to render this email type
     */
    public String template() {
        return templateFile;
    }

    /**
     * @return the message key of the localized e-mail subject
     */
    public String subjectKey() {
        return subjectMessageKey;
    }

    /**
     * @return the outbox event type recorded when this e-mail is prepared
     */
    public String eventType() {
        return outboxEventType;
    }
}
