package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * A record of {@code privacy.events} that breaks its contract (unknown
 * producer, missing execution id, bad payload). Retrying cannot fix it, so the
 * error handler parks it in the dead-letter topic right away.
 */
public class PrivacyEventPoisonException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** @param message why the record is poison; never the record itself */
    public PrivacyEventPoisonException(String message) {
        super(message);
    }
}
