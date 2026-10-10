package ar.edu.utn.frc.tup.p4.usersservice.users.services;

/**
 * Policy for deciding whether to notify the user upon a login from a new device.
 */
public enum LoginAlertPolicy {
    /** Issue a notification if the device or location is new (e.g. password+2FA, Google). */
    NOTIFY_IF_NEW,
    
    /** Only record the login history silently (e.g. magic link, invitations). */
    RECORD_ONLY
}
