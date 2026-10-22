package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditActorType;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One row of the terms audit log, as an admin reads it. Read-only: nothing here can be sent back.
 *
 * @param id the row's id
 * @param occurredAt when it happened
 * @param action what happened
 * @param actorType whether an admin, a person or the platform did it
 * @param actor the account that did it, or {@code null} when it was the platform
 * @param user the account the event is about, for acceptances, or {@code null}
 * @param versionId the version the event is about, or {@code null}
 * @param versionCode the code of that version at the time, or {@code null}
 * @param details what the action carried, or {@code null}
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsAuditEntryResponse(
        String id,
        @JsonProperty("occurred_at") Instant occurredAt,
        TermsAuditAction action,
        @JsonProperty("actor_type") TermsAuditActorType actorType,
        TermsAuditPersonResponse actor,
        TermsAuditPersonResponse user,
        @JsonProperty("version_id") String versionId,
        @JsonProperty("version_code") String versionCode,
        String details) {
}
