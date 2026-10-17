package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.InvitationTokenRevokedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Administrative revocation of invitation links. Every revocation is audited
 * FIRST, in the caller's transaction, and only then applied to Redis: if the
 * outbox write fails, nothing has been deleted yet. The operation is
 * idempotent, so repeating it is safe and answers 204.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past the cap.
@Service
public class InvitationRevocationService {

    /** The permitted users/ boundary into Redis. */
    private final InvitationTokenService tokens;

    /** Writes the audit event to the transactional outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * @param invitationTokenService token state in Redis
     * @param accountEventPublisher writes the audit trail to the outbox
     * @param kafkaTopics topic catalogue
     */
    public InvitationRevocationService(InvitationTokenService invitationTokenService,
                                       AccountEventPublisher accountEventPublisher,
                                       KafkaTopicsProperties kafkaTopics) {
        this.tokens = invitationTokenService;
        this.events = accountEventPublisher;
        this.topics = kafkaTopics;
    }

    /**
     * Revokes the live links of a cohort, or of one (cohort, e-mail) pair.
     *
     * @param courseCohortId cohort whose links are revoked
     * @param email the address to revoke, or {@code null} for the whole cohort
     * @param actor the administrator performing the revocation
     */
    @Transactional
    public void revoke(UUID courseCohortId, String email, UUID actor) {
        UUID sourceOrganizationId = tokens.organizationForCohort(courseCohortId)
                .orElseThrow(() -> new IllegalStateException("The cohort has no persisted organization."));
        revoke(courseCohortId, email, actor, sourceOrganizationId);
    }

    /** Revokes only invitations whose persisted organization matches the trusted caller context.
     * @param courseCohortId cohort whose links are revoked
     * @param email address to revoke, or null for the whole cohort
     * @param actor authenticated administrator
     * @param organizationId trusted gateway organization context
     */
    @Transactional
    public void revoke(UUID courseCohortId, String email, UUID actor, UUID organizationId) {
        UUID sourceOrganizationId = tokens.organizationForCohort(courseCohortId).orElse(null);
        if (sourceOrganizationId == null) {
            return;
        }
        if (!sourceOrganizationId.equals(organizationId)) {
            throw ApiException.routeNotFound();
        }
        events.publish(topics.identityAuditEvents(), courseCohortId.toString(),
                "INVITATION_TOKEN_REVOKED", 1,
                new AccountEventPublisher.EventSource("course-cohort", courseCohortId,
                        sourceOrganizationId),
                new InvitationTokenRevokedPayload(courseCohortId, email, actor, Instant.now()));
        if (email == null || email.isBlank()) {
            tokens.revokeCohort(courseCohortId);
        } else {
            tokens.revoke(courseCohortId, email);
        }
    }
}
