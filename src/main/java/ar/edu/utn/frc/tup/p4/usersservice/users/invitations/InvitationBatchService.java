package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsClassifiedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsClassifiedPayload.ClassifiedEntryPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload.InvitationEntryPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.InvitationTokenIssuedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Applies one E1 batch: classifies every roster e-mail, issues or reuses its
 * magic link and writes E2, the E4 mails and the token-issued audit trail to
 * the outbox in ONE transaction (AGENTS.md rule 8). Idempotent by eventId
 * (contract rule 1): a redelivery of the same batch changes nothing.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past 6 lines.
@Service
public class InvitationBatchService {

    /** Logs batch outcomes; never a token, a link or an e-mail (rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationBatchService.class);

    /** E1, as validated by the listener and recorded with the claim. */
    private static final String EVENT_TYPE = "COHORT_INVITATIONS_REQUESTED";

    /** E2, this service's answer on {@code users.events}. */
    private static final String CLASSIFIED_EVENT_TYPE = "COHORT_INVITATIONS_CLASSIFIED";

    /** Audit event written once per issued or rotated token. */
    private static final String TOKEN_ISSUED_EVENT_TYPE = "INVITATION_TOKEN_ISSUED";

    /** Version fixed by the shared contract. */
    private static final int EVENT_VERSION = 1;

    /** Outbox aggregate of E2 and the audit trail: one per roster entry. */
    private static final String ROSTER_AGGREGATE = "roster-entry";

    /** Resolves the newest account per e-mail, deactivated rows included. */
    private final UserRepository repo;

    /** Resolves the trusted origin organization for this course batch. */
    private final OrganizationRepository organizations;

    /** Temporary trusted source while Courses omits organization_id. */
    private final CourseOriginProperties courseOrigin;

    /** Idempotency guard: records every processed event id (DEC-13). */
    private final ProcessedEventRepository processedEvents;

    /** Applies the contract's classification table. */
    private final InvitationClassifier classifier;

    /** Issues, keeps and rotates the invitation tokens. */
    private final InvitationTokenService tokens;

    /** Writes E2 and the audit events to the transactional outbox. */
    private final AccountEventPublisher events;

    /** Queues the E4 mail requests. */
    private final NotificationEventPublisher mails;

    /** Topic catalogue for users.events and identity.audit.events. */
    private final KafkaTopicsProperties topics;

    /** Invitation settings: batch size. */
    private final InvitationProperties properties;

    /** Public URL of the frontend, used in the invitation links. */
    private final String frontUrl;

    /**
     * @param userRepository resolves the newest account per e-mail
     * @param organizationRepository resolves the course's source slug
     * @param processedEventRepository idempotency guard (DEC-13)
     * @param invitationClassifier classification table of the contract
     * @param invitationTokenService token issue/keep/rotate and counters
     * @param accountEventPublisher writes E2 and the audit trail to the outbox
     * @param notificationEventPublisher queues the E4 mails
     * @param kafkaTopics topic catalogue
     * @param invitationProperties batch size and TTL ceiling
     * @param frontendUrl public URL of the frontend
     * @param originProperties temporary trusted source until Courses sends organization_id
     */
    public InvitationBatchService(UserRepository userRepository,
                                  OrganizationRepository organizationRepository,
                                  ProcessedEventRepository processedEventRepository,
                                  InvitationClassifier invitationClassifier,
                                  InvitationTokenService invitationTokenService,
                                  AccountEventPublisher accountEventPublisher,
                                  NotificationEventPublisher notificationEventPublisher,
                                  KafkaTopicsProperties kafkaTopics,
                                  InvitationProperties invitationProperties,
                                  @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl,
                                  CourseOriginProperties originProperties) {
        this.repo = userRepository;
        this.organizations = organizationRepository;
        this.courseOrigin = originProperties;
        this.processedEvents = processedEventRepository;
        this.classifier = invitationClassifier;
        this.tokens = invitationTokenService;
        this.events = accountEventPublisher;
        this.mails = notificationEventPublisher;
        this.topics = kafkaTopics;
        this.properties = invitationProperties;
        this.frontUrl = frontendUrl;
    }

    /**
     * Classifies the batch and writes E2, E4 and the audit trail in the
     * caller's transaction. A repeated eventId is a verifiable no-op.
     *
     * @param eventId identifier of the E1 event, for idempotency
     * @param batch the request Cursos published
     */
    @Transactional
    public void handle(UUID eventId, CohortInvitationsRequestedPayload batch) {
        handle(eventId, null, batch);
    }

    /** Applies a batch after reconciling its payload and envelope scope.
     * @param eventId identifier of the E1 event, for idempotency
     * @param envelopeOrganizationId organization carried by the Kafka envelope
     * @param batch the request Courses published
     */
    @Transactional
    public void handle(UUID eventId, UUID envelopeOrganizationId, CohortInvitationsRequestedPayload batch) {
        if (envelopeOrganizationId != null && batch.organizationId() != null
                && !envelopeOrganizationId.equals(batch.organizationId())) {
            throw new IllegalStateException("Invitation event organization does not match its payload");
        }
        UUID reportedOrganizationId = batch.organizationId() != null
                ? batch.organizationId() : envelopeOrganizationId;
        Organization origin = originOrganization(reportedOrganizationId);
        // DEC-13: claim returns whether the id was inserted. A duplicate does
        // not throw, so this transaction is not left rollback-only. The claim
        // is made BEFORE any token is issued: a retry of the same eventId must
        // not rotate links.
        if (!processedEvents.claim(eventId.toString(), EVENT_TYPE)) {
            LOG.debug("KAFKA_EVENT_DUPLICATE eventId={}", eventId);
            return;
        }

        Duration requestedTtl = Duration.ofSeconds(batch.linkTtlSeconds());
        List<ClassifiedEntryPayload> classified = new ArrayList<>();
        List<InvitationMail> pendingMails = new ArrayList<>();
        for (List<InvitationEntryPayload> chunk : chunk(batch.entries(), properties.batchSize())) {
            Map<String, User> accounts = classifier.latestByEmail(
                    repo.findByOrganizationIdAndEmailIn(origin.getId(), emailsOf(chunk)));
            for (InvitationEntryPayload entry : chunk) {
                classifyEntry(batch, entry, origin, accounts, requestedTtl, classified, pendingMails);
            }
        }

        events.publish(topics.usersEvents(), batch.courseCohortId().toString(), CLASSIFIED_EVENT_TYPE,
                EVENT_VERSION, new AccountEventPublisher.EventSource(ROSTER_AGGREGATE,
                        batch.courseCohortId(), origin.getId()),
                new CohortInvitationsClassifiedPayload(batch.batchId(), batch.courseCohortId(), classified));
        pendingMails.forEach(mail -> sendInvitationMail(batch, origin, mail));
        LOG.info("COHORT_INVITATIONS_CLASSIFIED batchId={} courseCohortId={} entries={} mails={}",
                batch.batchId(), batch.courseCohortId(), classified.size(), pendingMails.size());
    }

    private void classifyEntry(CohortInvitationsRequestedPayload batch, InvitationEntryPayload entry,
                               Organization origin,
                               Map<String, User> accounts, Duration requestedTtl,
                               List<ClassifiedEntryPayload> classified, List<InvitationMail> pendingMails) {
        String email = normalize(entry.email());
        InvitationClassification classification = classifier.classify(accounts.get(email));
        if (classification.isSkipped()) {
            classified.add(new ClassifiedEntryPayload(entry.rosterEntryId(),
                    classification.kind().name(), classification.reason().name(), null));
            return;
        }
        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(batch.courseCohortId(),
                email, entry.rosterEntryId(), classification.kind(), batch.courseName(), requestedTtl,
                batch.resend(), origin.getId()));
        classified.add(new ClassifiedEntryPayload(entry.rosterEntryId(),
                classification.kind().name(), null, issue.state().expiresAt()));
        if (issue.mailRequired()) {
            pendingMails.add(new InvitationMail(entry.rosterEntryId(), email,
                    classification.kind(), issue.secret(), issue.ttl()));
            events.publish(topics.identityAuditEvents(), entry.rosterEntryId().toString(),
                    TOKEN_ISSUED_EVENT_TYPE, EVENT_VERSION,
                    new AccountEventPublisher.EventSource(ROSTER_AGGREGATE, entry.rosterEntryId(), origin.getId()),
                    new InvitationTokenIssuedPayload(entry.rosterEntryId(), batch.courseCohortId(),
                            classification.kind(), issue.state().expiresAt()));
        }
    }

    private void sendInvitationMail(CohortInvitationsRequestedPayload batch, Organization origin,
                                    InvitationMail mail) {
        // RESUME reads as NEW: the person has no active account yet.
        EmailType type = mail.kind() == InvitationKind.EXISTING
                ? EmailType.COURSE_INVITATION_EXISTING
                : EmailType.COURSE_INVITATION_NEW;
        String baseUrl = frontUrl.endsWith("/") ? frontUrl.substring(0, frontUrl.length() - 1) : frontUrl;
        Map<String, Object> variables = Map.of(
                "materia", batch.courseName(),
                "enlace", baseUrl + "/o/" + origin.getSlug() + "/invitation#token=" + mail.secret(),
                "vence_en_horas", mail.ttl().toHours());
        UUID mailEventId = mails.send(type, ROSTER_AGGREGATE, mail.rosterEntryId(), origin.getId(),
                mail.rosterEntryId().toString(), mail.email(), variables);
        // The delivery result (E5) quotes this id back; without the join the
        // token could not be found and the result would be discarded.
        tokens.rememberMail(mail.secret(), mailEventId, mail.ttl());
    }

    private static List<String> emailsOf(List<InvitationEntryPayload> chunk) {
        return chunk.stream().map(entry -> normalize(entry.email())).toList();
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private Organization originOrganization(UUID eventOrganizationId) {
        UUID organizationId = courseOrigin.resolveEvent(eventOrganizationId);
        if (organizationId == null) {
            throw new IllegalStateException("Course origin organization is not configured");
        }
        Organization origin = organizations.findById(organizationId)
                .orElseThrow(() -> new IllegalStateException("Course origin organization does not exist"));
        if (origin.getStatus() != Organization.Status.ACTIVE) {
            throw new IllegalStateException("Course origin organization is not active");
        }
        return origin;
    }

    private static <T> List<List<T>> chunk(List<T> values, int size) {
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < values.size(); from += size) {
            chunks.add(values.subList(from, Math.min(from + size, values.size())));
        }
        return chunks;
    }

    /**
     * An invitation mail waiting for the token that goes in its link.
     *
     * @param rosterEntryId entry the link belongs to, E4's key
     * @param email normalized destination address
     * @param kind classification the mail text is chosen by
     * @param secret plaintext token to embed in the link
     * @param ttl effective TTL of the link, for vence_en_horas
     */
    private record InvitationMail(UUID rosterEntryId, String email, InvitationKind kind,
                                  String secret, Duration ttl) {
    }
}
