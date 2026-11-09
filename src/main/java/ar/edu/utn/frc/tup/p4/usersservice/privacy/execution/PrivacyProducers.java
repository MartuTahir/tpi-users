package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException;

import java.util.Locale;

/** Helpers to read who produced a record of {@code privacy.events}. */
public final class PrivacyProducers {

    private PrivacyProducers() {
    }

    /**
     * The producer of an envelope is the service name of the platform, with
     * or without the repository prefix and suffix.
     *
     * @param producer the producer field of the envelope, or null
     * @return the short service name, or null
     */
    public static String normalize(String producer) {
        if (producer == null) {
            return null;
        }
        String name = producer.toLowerCase(Locale.ROOT).trim();
        if (name.startsWith("tpi-")) {
            name = name.substring("tpi-".length());
        }
        return name.endsWith("-service") ? name.substring(0, name.length() - "-service".length()) : name;
    }

    /**
     * @param reason why the record is poison
     * @return the exception that sends the record to the DLT
     */
    public static PrivacyEventPoisonException poison(String reason) {
        return new PrivacyEventPoisonException("privacy.events record rejected: " + reason);
    }
}
