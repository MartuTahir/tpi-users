package ar.edu.utn.frc.tup.p4.privacy.wire;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Payload of DATA_RIGHTS_REQUEST_RECEIVED. Ids and codes only.
 *
 * @param requestId       request id
 * @param requestNumber   DR-YYYY-NNNNNN
 * @param userId          person the request is about
 * @param type            ACCESS, RECTIFICATION, UPDATE, ERASURE, OBJECTION,
 *                        OBJECTION_LIFT or RESTRICTION
 * @param requesterType   SELF, LEGAL_REPRESENTATIVE, ATTORNEY or HEIR
 * @param responseChannel SCREEN, EMAIL or OFFICIAL_CHANNEL
 * @param locale          es, en or pt: language of the notices
 * @param dueAt           legal deadline, ISO-8601
 * @param institutionId   organization id, or the platform institution constant
 */
public record RequestReceivedPayload(
        @JsonProperty("request_id") String requestId,
        @JsonProperty("request_number") String requestNumber,
        @JsonProperty("user_id") String userId,
        String type,
        @JsonProperty("requester_type") String requesterType,
        @JsonProperty("response_channel") String responseChannel,
        String locale,
        @JsonProperty("due_at") String dueAt,
        @JsonProperty("institution_id") String institutionId) {
}
