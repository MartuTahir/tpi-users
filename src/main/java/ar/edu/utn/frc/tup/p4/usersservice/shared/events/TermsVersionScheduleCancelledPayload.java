package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * DEC-T15/DEC-T23 - published when an admin cancels a SCHEDULED terms
 * version (back to DRAFT), undoing a {@link TermsVersionScheduledPayload}
 * that may have already gone out. Lets {@code tpi-notifications} retire or
 * mark stale the advance notice it sent for this {@code versionCode}, if
 * its own model supports that - that part is up to them. Not consumed yet;
 * same open coordination issue as the other DEC-T15 events.
 *
 * @param versionCode the version whose schedule was just cancelled
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionScheduleCancelledPayload(String versionCode) {

    /**
     * Validates that the required field is present.
     *
     * @param versionCode the version whose schedule was just cancelled
     */
    public TermsVersionScheduleCancelledPayload {
        Objects.requireNonNull(versionCode, "versionCode is required");
    }
}
