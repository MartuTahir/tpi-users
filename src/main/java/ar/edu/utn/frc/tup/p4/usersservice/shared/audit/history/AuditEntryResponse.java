package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One entry of the audit log: a state of an audited row, who wrote it and what
 * that write changed. Every entry but the newest of a row is the state the row
 * had right before one of its updates; the newest is the row's current state.
 *
 * @param entityType the kind of audited entity
 * @param entityId   id of the audited row
 * @param version    position of the entry in its history table, {@code null}
 *                   for the current state, which is not in history yet
 * @param changedAt  instant the state was written
 * @param actorUser  user who wrote that state, when it was a person
 * @param actorService service that wrote that state, when it was a service
 * @param traceId    trace id of the request that wrote that state
 * @param snapshot   the audited columns, by name
 * @param current    whether this is the row's current state
 * @param changedFields names of the snapshot columns whose value differs from
 *                   the previous state of the same row, {@code null} when
 *                   there is no previous state (the row's first state)
 * @param action     what the entry did, read from the columns it changed
 */
// 11-component record: checkstyle requires one @param per component, which
// exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record AuditEntryResponse(@JsonProperty("entity_type") AuditEntityType entityType,
                                 @JsonProperty("entity_id") UUID entityId, Long version,
                                 @JsonProperty("changed_at") Instant changedAt,
                                 @JsonProperty("actor_user") UUID actorUser,
                                 @JsonProperty("actor_service") String actorService,
                                 @JsonProperty("trace_id") String traceId,
                                 Map<String, Object> snapshot,
                                 boolean current,
                                 @JsonProperty("changed_fields") List<String> changedFields,
                                 AuditAction action) {

    /**
     * @param named what the entry did
     * @return this entry with its action
     */
    public AuditEntryResponse withAction(AuditAction named) {
        return new AuditEntryResponse(entityType, entityId, version, changedAt, actorUser, actorService,
                traceId, snapshot, current, changedFields, named);
    }
}
