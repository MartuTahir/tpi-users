package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Use cases over the authorized-emails list and the professors' requests to
 * join it.
 */
// One @param per collaborator/component exceeds PMD's 6-line CommentSize cap
// in a few places below, same as UserService.
@SuppressWarnings("PMD.CommentSize")
@Service
public class WhitelistService {

    /** Repository of authorized emails. */
    private final EmailWhitelistRepository whitelist;

    /** Repository of the whitelist requests under review. */
    private final WhitelistRequestRepository requests;

    /** User repository, used to find the reviewers and the requester. */
    private final UserRepository users;

    /** Publisher that queues the notification emails. */
    private final NotificationEventPublisher mails;

    /** Publisher of whitelist audit events. */
    private final AccountEventPublisher events;

    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;

    /**
     * Creates the service with its collaborators.
     *
     * @param whitelistRepository repository of authorized emails
     * @param requestRepository repository of whitelist requests
     * @param userRepository repository of platform users
     * @param mailPublisher publisher that queues notification emails
     * @param eventPublisher publisher of whitelist audit events
     * @param topicProperties Kafka topic properties
     */
    public WhitelistService(EmailWhitelistRepository whitelistRepository,
                            WhitelistRequestRepository requestRepository,
                            UserRepository userRepository,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties topicProperties) {
        this.whitelist = whitelistRepository;
        this.requests = requestRepository;
        this.users = userRepository;
        this.mails = mailPublisher;
        this.events = eventPublisher;
        this.topics = topicProperties;
    }

    /**
     * The audit event of a whitelist entry being added, on the topic this
     * service owns.
     *
     * @param entryId the id of the created whitelist entry
     * @param email   the whitelisted email
     * @param role    the role authorized for that email
     * @param addedBy the id of the operator who added it
     */
    public record WhitelistEntryAddedPayload(String entryId, String email, String role, String addedBy) {
        /**
         * Validates that no field is null.
         *
         * @param entryId the id of the created whitelist entry
         * @param email   the whitelisted email
         * @param role    the role authorized for that email
         * @param addedBy the id of the operator who added it
         */
        // 4 components: one @param per component exceeds PMD's 6-line cap.
        public WhitelistEntryAddedPayload {
            Objects.requireNonNull(entryId, "entryId is required");
            Objects.requireNonNull(email, "email is required");
            Objects.requireNonNull(role, "role is required");
            Objects.requireNonNull(addedBy, "addedBy is required");
        }
    }

    /**
     * The audit event of a whitelist entry being removed, on the topic this
     * service owns.
     *
     * @param entryId   the id of the removed whitelist entry
     * @param removedBy the id of the operator who removed it
     */
    public record WhitelistEntryRemovedPayload(String entryId, String removedBy) {
        /**
         * Validates that no field is null.
         *
         * @param entryId   the id of the removed whitelist entry
         * @param removedBy the id of the operator who removed it
         */
        public WhitelistEntryRemovedPayload {
            Objects.requireNonNull(entryId, "entryId is required");
            Objects.requireNonNull(removedBy, "removedBy is required");
        }
    }

    /**
     * The audit event of a whitelist request being resolved, on the topic
     * this service owns.
     *
     * @param requestId      the id of the resolved request
     * @param requestedEmail the email that was requested
     * @param approved       whether the request was approved
     * @param resolvedBy     the id of the operator who resolved it
     */
    public record WhitelistRequestResolvedPayload(String requestId, String requestedEmail, boolean approved,
                                                   String resolvedBy) {
        /**
         * Validates that no field is null.
         *
         * @param requestId      the id of the resolved request
         * @param requestedEmail the email that was requested
         * @param approved       whether the request was approved
         * @param resolvedBy     the id of the operator who resolved it
         */
        // 4 components: one @param per component exceeds PMD's 6-line cap.
        public WhitelistRequestResolvedPayload {
            Objects.requireNonNull(requestId, "requestId is required");
            Objects.requireNonNull(requestedEmail, "requestedEmail is required");
            Objects.requireNonNull(resolvedBy, "resolvedBy is required");
        }
    }

    /**
     * Adds an email to the whitelist with the requested role.
     *
     * @param actor the admin performing the change
     * @param email the email to whitelist
     * @param rawRole PROFESSOR or GESTOR, still raw at the boundary
     * @return the id of the created whitelist entry
     */
    @Transactional
    public UUID add(UUID actor, String email, String rawRole) {
        // `rawRole` stays a raw string here, not the enum, for the same reason
        // it stays raw in AddEmailRequest: an invalid enum value at the HTTP
        // boundary would fail Jackson deserialization before Bean Validation
        // runs, producing a generic 400 instead of this explicit message.
        // Parsing it here - not in the controller - enforces the
        // PROFESSOR/GESTOR restriction for every caller, HTTP or not.
        Role effectiveRole = Role.PROFESSOR;
        if (rawRole != null && !rawRole.isBlank()) {
            try {
                effectiveRole = Role.valueOf(rawRole);
            } catch (IllegalArgumentException ignored) {
                throw ApiException.validation("Invalid role: '" + rawRole + "'. Must be PROFESSOR or GESTOR.");
            }
        }
        if (effectiveRole != Role.PROFESSOR && effectiveRole != Role.GESTOR) {
            throw ApiException.validation("The whitelist accepts only PROFESSOR or GESTOR.");
        }
        String normalized = email.toLowerCase(Locale.ROOT);
        if (whitelist.existsByEmailAndDeletedAtIsNull(normalized)) {
            throw ApiException.duplicateEmail();
        }
        EmailWhitelist created = whitelist.saveAndFlush(EmailWhitelist.create(normalized, effectiveRole, actor));

        events.publish(topics.userEvents(), created.getId().toString(), "WHITELIST-ENTRY-ADDED", 1,
                "whitelist", created.getId(),
                new WhitelistEntryAddedPayload(created.getId().toString(), normalized,
                        effectiveRole.name(), actor.toString()));

        return created.getId();
    }

    /**
     * Marks the whitelist entry as deleted.
     *
     * @param actor the admin performing the removal
     * @param id    the id of the entry to remove
     */
    @Transactional
    public void remove(UUID actor, UUID id) {
        EmailWhitelist e = whitelist.findById(id).orElseThrow(ApiException::accessDenied);
        e.remove();
        whitelist.save(e);

        events.publish(topics.userEvents(), id.toString(), "WHITELIST-ENTRY-REMOVED", 1,
                "whitelist", id,
                new WhitelistEntryRemovedPayload(id.toString(), actor.toString()));
    }

    /**
     * Lists the authorized emails, newest first.
     *
     * @return the active whitelist entries, newest first
     */
    @Transactional(readOnly = true)
    public List<WhitelistEntryResponse> list() {
        return whitelist.findAllByDeletedAtIsNullOrderByCreatedAtDesc().stream()
                .map(e -> new WhitelistEntryResponse(e.getId().toString(), e.getEmail(), e.getRole(),
                        e.getCreatedAt()))
                .toList();
    }

    /**
     * DEC-29 - the ADMIN's review queue, newest first.
     *
     * @return every whitelist request, newest first
     */
    @Transactional(readOnly = true)
    public List<WhitelistRequestResponse> listRequests() {
        return requests.findAll(Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                .map(r -> new WhitelistRequestResponse(r.getId().toString(), r.getRequestedEmail(),
                        r.getRequestedBy().toString(), r.getStatus(),
                        r.getReason() == null ? "" : r.getReason(),
                        r.getRejectionReason() == null ? "" : r.getRejectionReason(),
                        r.getCreatedAt()))
                .toList();
    }

    /**
     * Records a professor's request to add an email to the whitelist.
     *
     * @param professorId the professor making the request
     * @param email the requested email
     * @param reason the reason for the request
     * @return the id of the created request
     */
    @Transactional
    public UUID request(UUID professorId, String email, String reason) {
        // The unique key on pending_email makes the second open request fail.
        WhitelistRequest r = requests.saveAndFlush(
                WhitelistRequest.create(email, professorId, reason));

        // GESTOR now attends the review queue too, so it hears about new
        // requests as well.
        users.findAll().stream()
                .filter(u -> (u.getRole() == Role.ADMIN || u.getRole() == Role.GESTOR) && u.getDeletedAt() == null)
                .forEach(a -> mails.send(
                        EmailType.WHITELIST_SUBMISSION,
                        a.getId(),
                        a.getEmail(),
                        Map.of("emailSolicitado", r.getRequestedEmail(), "reason", reason)));
        return r.getId();
    }

    /**
     * DEC-29 - atomic: approving and adding to the whitelist happen together.
     *
     * @param adminId the admin resolving the request
     * @param requestId the request being resolved
     * @param approve {@code true} to approve, {@code false} to reject
     * @param rejectionReason the reason shown to the requester when rejecting
     */
    @Transactional
    public void resolve(UUID adminId, UUID requestId, boolean approve, String rejectionReason) {
        WhitelistRequest r = requests.findById(requestId).orElseThrow(ApiException::accessDenied);

        if (approve) {
            // request() is PROFESSOR-only (a colleague referral), so the role is
            // always PROFESSOR. The active_email unique key means an email can
            // only be whitelisted for one role at a time: if it is already
            // active under GESTOR (or another role), approving here would mark
            // the request APPROVED without ever inserting a usable PROFESSOR row.
            boolean alreadyProfessor = whitelist.existsByEmailAndRoleAndDeletedAtIsNull(
                    r.getRequestedEmail(), Role.PROFESSOR);
            if (!alreadyProfessor && whitelist.existsByEmailAndDeletedAtIsNull(r.getRequestedEmail())) {
                throw ApiException.validation(
                        "The email is already authorized under another role. Remove it from the whitelist before approving this request.");
            }
            r.approve(adminId);
            if (!alreadyProfessor) {
                whitelist.save(EmailWhitelist.create(r.getRequestedEmail(), Role.PROFESSOR, adminId));
            }
        } else {
            r.reject(adminId, rejectionReason);
        }
        requests.save(r);

        events.publish(topics.userEvents(), requestId.toString(), "WHITELIST-REQUEST-RESOLVED", 1,
                "whitelist-request", requestId,
                new WhitelistRequestResolvedPayload(requestId.toString(), r.getRequestedEmail(), approve,
                        adminId.toString()));

        users.findByIdAndDeletedAtIsNull(r.getRequestedBy()).ifPresent(professor ->
                mails.send(EmailType.WHITELIST_DECISION, professor.getId(), professor.getEmail(), Map.of(
                        "firstNames", professor.getFirstNames(),
                        "emailSolicitado", r.getRequestedEmail(),
                        "resultado", approve ? RequestStatus.APPROVED.name()
                                             : RequestStatus.REJECTED.name(),
                        "reason", rejectionReason == null ? "" : rejectionReason)));
    }
}
