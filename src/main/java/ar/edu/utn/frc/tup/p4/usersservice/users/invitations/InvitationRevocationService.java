package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.InvitationTokenRevokedPayload;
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

    /** Trusted organization scope for course-origin invitation events. */
    private final CourseOriginProperties courseOrigin;

    /**
     * @param invitationTokenService token state in Redis
     * @param accountEventPublisher writes the audit trail to the outbox
     * @param kafkaTopics topic catalogue
     * @param courseOriginProperties trusted course-origin organization
     */
    public InvitationRevocationService(InvitationTokenService invitationTokenService,
                                       AccountEventPublisher accountEventPublisher,
                                       KafkaTopicsProperties kafkaTopics,
                                       CourseOriginProperties courseOriginProperties) {
        this.tokens = invitationTokenService;
        this.events = accountEventPublisher;
        this.topics = kafkaTopics;
        this.courseOrigin = courseOriginProperties;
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
        events.publish(topics.identityAuditEvents(), courseCohortId.toString(),
                "INVITATION_TOKEN_REVOKED", 1,
                new AccountEventPublisher.EventSource("course-cohort", courseCohortId,
                        courseOrigin.courseOriginOrganizationId()),
                new InvitationTokenRevokedPayload(courseCohortId, email, actor, Instant.now()));
        if (email == null || email.isBlank()) {
            tokens.revokeCohort(courseCohortId);
        } else {
            tokens.revoke(courseCohortId, email);
        }
    }
}
