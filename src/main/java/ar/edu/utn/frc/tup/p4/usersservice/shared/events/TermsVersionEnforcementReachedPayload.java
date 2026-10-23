package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.Objects;

/**
 * DEC-T15 - published once, when the ACTIVE version's {@code enforcementDate}
 * is crossed (DEC-T01). Not consumed yet; see {@link TermsVersionPublishedPayload}.
 *
 * @param versionCode the version whose enforcement date was reached
 * @param enforcementDate the date that was reached
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionEnforcementReachedPayload(String versionCode, Instant enforcementDate) {

    /**
     * Validates that the required fields are present.
     *
     * @param versionCode the version whose enforcement date was reached
     * @param enforcementDate the date that was reached
     */
    public TermsVersionEnforcementReachedPayload {
        Objects.requireNonNull(versionCode, "versionCode is required");
        Objects.requireNonNull(enforcementDate, "enforcementDate is required");
    }
}
