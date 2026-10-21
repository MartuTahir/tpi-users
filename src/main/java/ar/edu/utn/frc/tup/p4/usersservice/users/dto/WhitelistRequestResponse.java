package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Row of the ADMIN/GESTOR review queue (DEC-29).
 *
 * @param id              the request id
 * @param email           the requested email
 * @param requestedBy     who made the request
 * @param status          the current request status
 * @param reason          the reason given by the requester
 * @param rejectionReason the rejection reason, when rejected
 * @param createdAt       when the request was created
 * @param expiresAt       the authoritative expiration deadline
 * @param resolvedAt      persisted approval or rejection time, otherwise null
 */
// 9-component record: checkstyle requires one @param per component, which
// exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record WhitelistRequestResponse(String id, String email,
                                       @JsonProperty("requested_by") String requestedBy,
                                       RequestStatus status, String reason,
                                       @JsonProperty("rejection_reason") String rejectionReason,
                                       @JsonProperty("created_at") Instant createdAt,
                                        @JsonProperty("expires_at") Instant expiresAt,
                                        @JsonProperty("resolved_at") Instant resolvedAt) {
    /**
     * @param row persisted request
     * @return existing public projection with additive resolution time
     */
    public static WhitelistRequestResponse from(WhitelistRequest row) {
        return new WhitelistRequestResponse(row.getId().toString(), row.getRequestedEmail(), row.getRequestedBy().toString(),
                row.getStatus(), row.getReason() == null ? "" : row.getReason(),
                row.getRejectionReason() == null ? "" : row.getRejectionReason(),
                row.getCreatedAt(), row.getExpiresAt(), row.getResolvedAt());
    }
}
