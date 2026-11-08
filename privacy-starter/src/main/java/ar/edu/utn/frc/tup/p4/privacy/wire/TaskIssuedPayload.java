package ar.edu.utn.frc.tup.p4.privacy.wire;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Payload of PRIVACY_TASK_ISSUED: a task for admins. Recipients are only ids,
 * computed by the resolver policy.
 *
 * @param taskId           task id
 * @param taskType         DATA_REQUEST_REVIEW, PEER_REVIEW, ...
 * @param referenceId      what the task is about (request id, template id)
 * @param institutionId    organization id, or the platform institution
 * @param resolverTier     ORGANIZATION, PLATFORM or PLATFORM_PEER
 * @param recipientUserIds admins that must act
 * @param dueAt            deadline, ISO-8601, or null
 */
public record TaskIssuedPayload(
        @JsonProperty("task_id") String taskId,
        @JsonProperty("task_type") String taskType,
        @JsonProperty("reference_id") String referenceId,
        @JsonProperty("institution_id") String institutionId,
        @JsonProperty("resolver_tier") String resolverTier,
        @JsonProperty("recipient_user_ids") List<String> recipientUserIds,
        @JsonProperty("due_at") String dueAt) {
}
