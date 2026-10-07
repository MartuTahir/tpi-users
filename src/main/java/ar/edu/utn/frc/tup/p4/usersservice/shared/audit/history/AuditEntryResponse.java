package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * One entry of the audit log: the state an audited row had right before one of
 * its updates.
 *
 * @param entityType the kind of audited entity
 * @param entityId   id of the audited row
 * @param version    position of the entry in its history table
 * @param changedAt  instant the snapshot state was written
 * @param actorUser  user who wrote that state, when it was a person
 * @param actorService service that wrote that state, when it was a service
 * @param traceId    trace id of the request that wrote that state
 * @param snapshot   the audited columns, by name
 */
// 8-component record: checkstyle requires one @param per component, which
// exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record AuditEntryResponse(@JsonProperty("entity_type") AuditEntityType entityType,
                                 @JsonProperty("entity_id") UUID entityId, Long version,
                                 @JsonProperty("changed_at") Instant changedAt,
                                 @JsonProperty("actor_user") UUID actorUser,
                                 @JsonProperty("actor_service") String actorService,
                                 @JsonProperty("trace_id") String traceId,
                                 Map<String, Object> snapshot) { }
