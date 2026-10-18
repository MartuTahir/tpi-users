package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.Objects;

/**
 * DEC-T15 - published when an admin schedules a terms version (DRAFT -&gt;
 * SCHEDULED), ahead of {@link TermsVersionPublishedPayload}: gives
 * {@code tpi-notifications} a chance to give users advance notice of a
 * coming change, instead of the first notice landing the same day the
 * version already becomes ACTIVE. Not consumed yet - registering it in
 * {@code tpi-notifications}' trigger catalog is a separate issue in that
 * repo, same as the other two DEC-T15 events.
 *
 * @param versionCode the version that was just scheduled
 * @param effectiveFrom when it is due to become ACTIVE
 * @param enforcementDate from when it will start blocking non-acceptors, or {@code null} if it never will
 * @param requiresApproval {@code enforcementDate != null} spelled out (DEC-T19), so a consumer
 *        doesn't have to know that convention
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionScheduledPayload(String versionCode, Instant effectiveFrom, Instant enforcementDate,
                                           Boolean requiresApproval) {

    /**
     * Validates that the required fields are present.
     *
     * @param versionCode the version that was just scheduled
     * @param effectiveFrom when it is due to become ACTIVE
     * @param enforcementDate from when it will start blocking non-acceptors, or {@code null}
     * @param requiresApproval whether this version will block non-acceptors from {@code enforcementDate}
     * @throws IllegalArgumentException if {@code requiresApproval} disagrees with {@code enforcementDate != null}
     */
    public TermsVersionScheduledPayload {
        Objects.requireNonNull(versionCode, "versionCode is required");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom is required");
        Objects.requireNonNull(requiresApproval, "requiresApproval is required");
        if (requiresApproval != (enforcementDate != null)) {
            throw new IllegalArgumentException("requiresApproval must be true exactly when enforcementDate is set");
        }
    }

    /**
     * @param versionCode the version that was just scheduled
     * @param effectiveFrom when it is due to become ACTIVE
     * @param enforcementDate from when it will start blocking non-acceptors, or {@code null} if it never will
     * @return a payload with {@code requiresApproval} derived from whether {@code enforcementDate} is set
     */
    public static TermsVersionScheduledPayload of(String versionCode, Instant effectiveFrom,
                                                   Instant enforcementDate) {
        return new TermsVersionScheduledPayload(versionCode, effectiveFrom, enforcementDate,
                enforcementDate != null);
    }
}
