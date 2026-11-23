package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Audit evidence of the life of an agent token, written to the outbox in the caller's
 * transaction. It names the token, never carries the secret, the hash or a JWT.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class AgentTokenAudit {

    /** Aggregate type the events are filed under. */
    private static final String AGGREGATE = "agent-pat";

    /** Transactional outbox publisher. */
    private final AccountEventPublisher events;

    /** Destination topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * Creates the audit writer.
     *
     * @param eventPublisher transactional outbox publisher
     * @param kafkaTopics destination topic catalogue
     */
    public AgentTokenAudit(AccountEventPublisher eventPublisher, KafkaTopicsProperties kafkaTopics) {
        this.events = eventPublisher;
        this.topics = kafkaTopics;
    }

    /**
     * A token was created.
     *
     * @param token the new token
     * @param at when
     */
    public void created(AgentPersonalAccessToken token, Instant at) {
        publish(token, "AGENT_PAT_CREATED", new Created(token.getId().toString(), token.getProfessorId().toString(),
                token.getClientId(), List.copyOf(token.getScopes()), token.getExpiresAt(), at));
    }

    /**
     * A token was exchanged for an agent JWT.
     *
     * @param token the token
     * @param jti identifier of the JWT that was issued
     * @param at when
     */
    public void exchanged(AgentPersonalAccessToken token, String jti, Instant at) {
        publish(token, "AGENT_PAT_EXCHANGED", new Exchanged(token.getId().toString(),
                token.getProfessorId().toString(), token.getClientId(), jti, at));
    }

    /**
     * An exchange of a known token was refused.
     *
     * @param token the token
     * @param reason fixed category of the refusal; never user input
     * @param at when
     */
    public void exchangeRejected(AgentPersonalAccessToken token, String reason, Instant at) {
        publish(token, "AGENT_PAT_EXCHANGE_REJECTED", new Rejected(token.getId().toString(),
                token.getProfessorId().toString(), reason, at));
    }

    /**
     * A token was revoked. Revoking twice writes another event: the request is idempotent,
     * the evidence of each request is not.
     *
     * @param token the token
     * @param by the owner, or null when the system revoked it
     * @param reason why
     * @param at when
     */
    public void revoked(AgentPersonalAccessToken token, UUID by, AgentTokenRevoker.Reason reason, Instant at) {
        publish(token, "AGENT_PAT_REVOKED", new Revoked(token.getId().toString(),
                token.getProfessorId().toString(), by == null ? null : by.toString(), reason.name(), at));
    }

    private void publish(AgentPersonalAccessToken token, String type, Object payload) {
        events.publish(topics.identityAuditEvents(), token.getId().toString(), type, 1,
                new AccountEventPublisher.EventSource(AGGREGATE, token.getId(), token.getOrganizationId()),
                payload);
    }

    private record Created(String patId, String professorId, String clientId, List<String> scopes,
                           Instant expiresAt, Instant occurredAt) {
    }

    private record Exchanged(String patId, String professorId, String clientId, String jti, Instant occurredAt) {
    }

    private record Rejected(String patId, String professorId, String reason, Instant occurredAt) {
    }

    private record Revoked(String patId, String professorId, String revokedBy, String reason, Instant occurredAt) {
    }
}
