package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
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
 */
// 8-component record: checkstyle requires one @param per component, which
// exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record WhitelistRequestResponse(String id, String email,
                                       @JsonProperty("requested_by") String requestedBy,
                                       RequestStatus status, String reason,
                                       @JsonProperty("rejection_reason") String rejectionReason,
                                       @JsonProperty("created_at") Instant createdAt,
                                       @JsonProperty("expires_at") Instant expiresAt) { }
