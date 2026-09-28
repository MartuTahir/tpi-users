package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The audit event of a whitelist request being resolved, on the
 * {@code identity.audit.events} topic.
 *
 * @param requestId      the id of the resolved request
 * @param requestedEmail the email that was requested
 * @param approved       whether the request was approved
 * @param resolvedBy     the id of the operator who resolved it
 */
// 4 components: one @param per component exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record WhitelistRequestResolvedPayload(String requestId, String requestedEmail, boolean approved,
                                               String resolvedBy) {
    /**
     * Validates that no field is null.
     *
     * @param requestId      the id of the resolved request
     * @param requestedEmail the email that was requested
     * @param approved       whether the request was approved
     * @param resolvedBy     the id of the operator who resolved it
     */
    public WhitelistRequestResolvedPayload {
        Objects.requireNonNull(requestId, "requestId is required");
        Objects.requireNonNull(requestedEmail, "requestedEmail is required");
        Objects.requireNonNull(resolvedBy, "resolvedBy is required");
    }
}
