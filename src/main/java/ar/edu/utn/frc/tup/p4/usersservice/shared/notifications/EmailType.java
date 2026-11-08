package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

/**
 * DEC-45c - registry of email requests and their notifications-service
 * event type. {@code eventType} and each call site's variables are a contract
 * with tpi-notifications' {@code app.mailing.templates} catalog: renaming or
 * dropping one without updating that catalog silently breaks delivery.
 */
public enum EmailType {

    /** 2FA login code. Vars: firstNames, code. */
    TWO_FACTOR_CODE("EMAIL_2FA"),
    /** Activates a new account. Vars: firstNames, enlace. */
    ACCOUNT_ACTIVATION("EMAIL_ACCOUNT_ACTIVATION"),
    /** Resets a forgotten password. Vars: firstNames, enlace. */
    RESET_PASSWORD("EMAIL_RESET_PASSWORD"),
    /** Code sent to the institutional mailbox before a backup address is stored. */
    SECONDARY_EMAIL_CHANGE_CODE("EMAIL_SECONDARY_EMAIL_CHANGE_CODE"),
    /** Proof link for a newly stored backup mailbox. Vars: firstNames, enlace. */
    SECONDARY_EMAIL_VERIFICATION("EMAIL_SECONDARY_EMAIL_VERIFICATION"),
    /** Link-Google code. Vars: firstNames, code, correo. */
    GOOGLE_LINK_CODE("EMAIL_GOOGLE_LINK_CODE"),
    /** Whitelist request pending. Vars: firstNames, accountStatus. */
    REQUEST_PENDING("EMAIL_WHITELIST_REQUEST_PENDING"),
    /** Whitelisting request resolved. Vars: firstNames. */
    WHITELISTING_RESOLVED("EMAIL_WHITELIST_REQUEST_RESOLVED"),
    /** Break-glass access alert. Vars: adminId. */
    BREAKGLASS_ALERT("EMAIL_BREAKGLASS_ALERT"),
    /** Gated proposal; dedicated external catalog/template registration is pending. */
    ADMIN_MFA_EMERGENCY_USED("EMAIL_ADMIN_MFA_EMERGENCY_USED"),
    /** Whitelist request submitted. Vars: emailSolicitado, reason. */
    WHITELIST_SUBMISSION("EMAIL_WHITELIST_SUBMISSION"),
    /** Invites an authorized staff member to register. Vars: role, enlace. */
    WHITELIST_REGISTRATION_INVITATION("EMAIL_WHITELIST_REGISTRATION_INVITATION"),
    /** Mandatory staff invitation link. Vars: role, enlace. */
    STAFF_INVITATION("EMAIL_STAFF_INVITATION"),
    /**
     * Whitelist decision. Vars: firstNames, emailSolicitado, resultado, reason.
     */
    WHITELIST_DECISION("EMAIL_WHITELIST_DECISION"),
    /** Bulk invitation for an existing account. Vars: materia, enlace, vence_en_horas. */
    COURSE_INVITATION_EXISTING("EMAIL_COURSE_INVITATION_EXISTING"),
    /**
     */
    COURSE_INVITATION_NEW("EMAIL_COURSE_INVITATION_NEW"),
    /** Generic "you signed in" notice for a magic link. Vars: firstNames, fecha. */
    LOGIN_NOTICE("EMAIL_LOGIN_NOTICE"),
    /**
     * Suspicious login from an unknown device or place.
     * Vars: firstNames, fecha, dispositivo, ubicacion.
     */
    NEW_DEVICE_LOGIN("EMAIL_NEW_DEVICE_LOGIN"),
    /** Security notice: password changed. Vars: firstNames. */
    SECURITY_PASSWORD_CHANGED("EMAIL_PASSWORD_CHANGED"),
    /** Security notice: session remotely closed. Vars: firstNames. */
    SECURITY_SESSION_CLOSED("EMAIL_REMOTE_LOGOUT"),
    /**
     * Step of a data-rights request, to the person. Vars: kind, number, type,
     * status, locale, dueAt, norm (rejections), aaipNotice (rejections, expiry).
     */
    PRIVACY_REQUEST_UPDATE("EMAIL_PRIVACY_REQUEST_UPDATE"),
    /** Task for admins, no identity. Vars: taskType, number, dueAt, locale. */
    PRIVACY_TASK_NOTICE("EMAIL_PRIVACY_TASK_NOTICE");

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
