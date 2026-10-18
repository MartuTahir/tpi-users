package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.time.Instant;
import java.util.Objects;

/**
 * DEC-T15 - published when any terms version becomes ACTIVE (DEC-T01). Not
 * consumed yet: registering it in {@code tpi-notifications}' trigger catalog,
 * so the in-app bell shows it, is a separate issue in that repo.
 *
 * @param versionCode the version that became ACTIVE
 * @param effectiveFrom when it became ACTIVE
 * @param enforcementDate from when it starts blocking non-acceptors, or {@code null} if it never does
 * @param requiresApproval {@code enforcementDate != null} spelled out (DEC-T19), so a consumer
 *        doesn't have to know that convention; a {@code Boolean}, not a primitive, so a consumer
 *        deserializing an outbox row written before this field existed reads {@code null}
 *        (unknown), never a silently wrong {@code false}
 */
// Checkstyle requires one @param line per component; PMD's CommentSize caps a comment at 6 lines.
@SuppressWarnings("PMD.CommentSize")
public record TermsVersionPublishedPayload(String versionCode, Instant effectiveFrom, Instant enforcementDate,
                                           Boolean requiresApproval) {

    /**
     * Validates that the required fields are present.
     *
     * @param versionCode the version that became ACTIVE
     * @param effectiveFrom when it became ACTIVE
     * @param enforcementDate from when it starts blocking non-acceptors, or {@code null}
     * @param requiresApproval whether this version blocks non-acceptors from {@code enforcementDate}
     */
    public TermsVersionPublishedPayload {
        Objects.requireNonNull(versionCode, "versionCode is required");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom is required");
    }

    /**
     * @param versionCode the version that became ACTIVE
     * @param effectiveFrom when it became ACTIVE
     * @param enforcementDate from when it starts blocking non-acceptors, or {@code null} if it never does
     * @return a payload with {@code requiresApproval} derived from whether {@code enforcementDate} is set
     */
    public static TermsVersionPublishedPayload of(String versionCode, Instant effectiveFrom,
                                                   Instant enforcementDate) {
        return new TermsVersionPublishedPayload(versionCode, effectiveFrom, enforcementDate,
                enforcementDate != null);
    }
}
