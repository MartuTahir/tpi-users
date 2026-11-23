package ar.edu.utn.frc.tup.p4.usersservice.users.services.impl;

import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationProgressPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.InvitationSessionIssuedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.InvitationTokenLockedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationClassifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenState;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Redeems an invitation magic link: asks Courses about the code outside any
 * transaction, spends one wrong-code attempt per {@code NOT_MEMBER} and, when
 * the code matches, consumes the token, activates the account and writes E3
 * ({@code REDEEMED}), the session audit and {@code EMAIL_LOGIN_NOTICE}.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past the cap.
@Service
public class InvitationRedemptionServiceImpl implements InvitationRedemptionService {

    /** Logs lock and rollback decisions; never a token or an e-mail. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationRedemptionServiceImpl.class);

    /** E3 type on users.events. */
    private static final String PROGRESS_EVENT_TYPE = "COHORT_INVITATION_PROGRESS";

    /** Audit type of an emitted magic-link session. */
    private static final String SESSION_ISSUED_EVENT_TYPE = "INVITATION_SESSION_ISSUED";

    /** Audit type of a burned link. */
    private static final String TOKEN_LOCKED_EVENT_TYPE = "INVITATION_TOKEN_LOCKED";

    /** Version fixed by the shared contract. */
    private static final int EVENT_VERSION = 1;

    /** Outbox aggregate of E3 and its audit trail. */
    private static final String COHORT_AGGREGATE = "course-cohort";

    /** Outbox aggregate of the session audit. */
    private static final String USER_AGGREGATE = "user";

    /** Token state and counters in Redis. */
    private final InvitationTokenService tokens;

    /** Account rows, active only: a closed account never redeems. */
    private final UserRepository repo;

    /** Roster check over HTTP, through the gateway. */
    private final CourseRosterClient roster;

    /** Writes E3 and the audit trail to the transactional outbox. */
    private final AccountEventPublisher events;

    /** Queues the login-notice mail. */
    private final NotificationEventPublisher mails;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /** Wrong-code budget and TTL settings. */
    private final InvitationProperties properties;

    /** Per-token budget of the redeem endpoint. */
    private final EphemeralTokenService ephemeral;

    /** Opens the short transaction that records a locked token. */
    private final TransactionTemplate tx;

    /** Publishes the directory copy of a student that just became ACTIVE. */
    private final UserUpsertedPublisher userUpserted;

    /**
     * @param invitationTokenService token state in Redis
     * @param userRepository active account rows
     * @param courseRosterClient roster check over HTTP
     * @param accountEventPublisher writes E3 and the audit trail to the outbox
     * @param notificationEventPublisher queues the login notice
     * @param kafkaTopics topic catalogue
     * @param invitationProperties wrong-code budget and TTL settings
     * @param ephemeralTokenService per-token budget of the redeem endpoint
     * @param transactionManager opens the locked-token transaction
     * @param userUpsertedPublisher publishes the directory copy of a student that became ACTIVE
     */
    public InvitationRedemptionServiceImpl(InvitationTokenService invitationTokenService,
                                           UserRepository userRepository,
                                           CourseRosterClient courseRosterClient,
                                           AccountEventPublisher accountEventPublisher,
                                           NotificationEventPublisher notificationEventPublisher,
                                           KafkaTopicsProperties kafkaTopics,
                                           InvitationProperties invitationProperties,
                                           EphemeralTokenService ephemeralTokenService,
                                           PlatformTransactionManager transactionManager,
                                           UserUpsertedPublisher userUpsertedPublisher) {
        this.tokens = invitationTokenService;
        this.repo = userRepository;
        this.roster = courseRosterClient;
        this.events = accountEventPublisher;
        this.mails = notificationEventPublisher;
        this.topics = kafkaTopics;
        this.properties = invitationProperties;
        this.ephemeral = ephemeralTokenService;
        this.tx = new TransactionTemplate(transactionManager);
        this.userUpserted = userUpsertedPublisher;
    }

    /** Verifies an invitation code in the platform namespace.
     *
     * @implSpec Overrides must preserve the constant invalid-token response and rate limit.
     * @param token student invitation token
     * @param invitationCode course invitation code
     * @return the roster result for the invitation
     */
    @Override
    public CourseCheck verifyCourseCode(String token, String invitationCode) {
        return verifyCourseCode(token, invitationCode, null);
    }

    /** Verifies a course invitation code in the selected organization.
     *
     * @implSpec Overrides must bind invitation state before account and roster checks.
     * @param token student invitation token
     * @param invitationCode course invitation code
     * @param organizationId organization scope, or null for platform accounts
     * @return the roster result for the invitation
     */
    @Override
    public CourseCheck verifyCourseCode(String token, String invitationCode, UUID organizationId) {
        String namespace = organizationId == null ? "platform" : organizationId.toString();
        ephemeral.checkRateLimit("invitation-redeem", namespace + ":" + TokenHashing.sha256Base64Url(token),
                        properties.rate().redeemWindow(), properties.rate().redeemMax())
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
        Optional<InvitationTokenState> peeked = tokens.peek(token)
                .filter(state -> organizationId != null && organizationId.equals(state.organizationId()));
        if (peeked.isEmpty()) {
            return CourseCheck.INVALID_TOKEN;
        }
        InvitationTokenState state = peeked.get();
        Optional<User> account = redeemableAccount(organizationId, state.email());
        if (account.isEmpty()) {
            return CourseCheck.INVALID_TOKEN;
        }
        CourseRosterCheck rosterCheck = roster.checkScoped(invitationCode, state.email(), state.organizationId());
        if (rosterCheck.membership() == RosterMembership.MEMBER
                && rosterCheck.membershipIn(state.organizationId()) != RosterMembership.MEMBER) {
            return CourseCheck.INVALID_TOKEN;
        }
        // The code must be the invited cohort's own: a code of another cohort the
        // student is listed in is just a wrong code, and spends an attempt like one.
        RosterMembership membership = rosterCheck.membershipInCohort(state.courseCohortId());
        if (rosterCheck.membership() == RosterMembership.MEMBER && membership == RosterMembership.NOT_MEMBER) {
            LOG.info("INVITATION_CODE_OF_ANOTHER_COHORT courseCohortId={}", state.courseCohortId());
        }
        return switch (membership) {
            case MEMBER -> CourseCheck.MEMBER;
            case UNAVAILABLE -> CourseCheck.UNAVAILABLE;
            case NOT_MEMBER -> spendAttempt(token, state, account.get());
        };
    }

    /** Redeems an invitation in the platform namespace.
     *
     * @implSpec Overrides must keep redemption inside the caller's transaction and restore the link on rollback.
     * @param token student invitation token
     * @return the redeemed account identifier
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID redeem(String token) {
        return redeem(token, null);
    }

    /** Redeems an invitation only in the selected organization.
     *
     * @implSpec Overrides must bind the token to the organization and preserve transactional rollback behavior.
     * @param token student invitation token
     * @param organizationId organization scope, or null for platform accounts
     * @return the redeemed account identifier
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID redeem(String token, UUID organizationId) {
        InvitationTokenState state = tokens.consume(token).orElseThrow(ApiException::invalidInvitation);
        // DEC-47: Redis does not roll back with MySQL. If anything after this
        // throws, the student keeps a usable link instead of a dead one.
        OnRollback.run(() -> tokens.restore(token, state));
        if (organizationId != null && !organizationId.equals(state.organizationId())) {
            throw ApiException.invalidInvitation();
        }

        User u = repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, state.email())
                .orElseThrow(ApiException::invalidInvitation);
        // Rule 3 of the contract: re-classify when the link is used. A closed
        // account is never recreated and never activated.
        if (InvitationClassifier.isDeactivated(u) || u.getRole() != Role.STUDENT) {
            throw ApiException.invalidInvitation();
        }
        if (u.getAccountStatus() == AccountStatus.PENDING_EMAIL) {
            // The OTP was not verified. The token revives on rollback, so the
            // student can go back to the registration step.
            throw ApiException.pendingAccount(u.getAccountStatus());
        }
        boolean activated = u.activateAfterCourseValidation();
        repo.save(u);
        if (activated) {
            userUpserted.publish(u);
        }
        tokens.clearCodeAttempts(state.courseCohortId(), state.email());

        Instant now = Instant.now();
        events.publish(topics.usersEvents(), state.courseCohortId().toString(), PROGRESS_EVENT_TYPE,
                EVENT_VERSION, new AccountEventPublisher.EventSource(COHORT_AGGREGATE,
                        state.courseCohortId(), state.organizationId()),
                new CohortInvitationProgressPayload(state.rosterEntryId(), state.courseCohortId(),
                        "REDEEMED", u.getId(), u.getLegajo(), now));
        events.publish(topics.identityAuditEvents(), u.getId().toString(), SESSION_ISSUED_EVENT_TYPE,
                EVENT_VERSION, USER_AGGREGATE, u.getId(),
                new InvitationSessionIssuedPayload(u.getId(), state.rosterEntryId(),
                        state.courseCohortId(), now));
        // Same transaction as the session: the owner of the mailbox learns
        // about every magic-link login (contract decision 3).
        mails.send(EmailType.LOGIN_NOTICE, u.getId(), u.getEmail(),
                Map.of("firstNames", u.getFirstNames(), "fecha", now.toString()));
        return u.getId();
    }

    private Optional<User> redeemableAccount(UUID organizationId, String email) {
        // findByIdAndDeletedAtIsNull through its e-mail sibling: a deactivated
        // account is logically deleted and therefore unfindable, which is the
        // generic 404 the anti-enumeration rule asks for.
        return repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, email)
                .filter(u -> u.getRole() == Role.STUDENT);
    }

    private CourseCheck spendAttempt(String token, InvitationTokenState state, User account) {
        int attempts = tokens.recordCodeAttempt(state.courseCohortId(), state.email());
        if (attempts >= properties.maxCodeAttempts()) {
            lockInTransaction(token, state, account, attempts);
            LOG.info("INVITATION_TOKEN_LOCKED courseCohortId={} attempts={}",
                    state.courseCohortId(), attempts);
            return CourseCheck.LOCKED;
        }
        return CourseCheck.NOT_MEMBER;
    }

    private void lockInTransaction(String token, InvitationTokenState state, User account, int attempts) {
        tx.executeWithoutResult(status -> {
            // Redis cannot roll back with MySQL; restore the link if either
            // revocation or the outbox writes fail in this transaction.
            OnRollback.run(() -> tokens.restore(token, state));
            tokens.revoke(state.courseCohortId(), state.email());
            Instant now = Instant.now();
            events.publish(topics.usersEvents(), state.courseCohortId().toString(), PROGRESS_EVENT_TYPE,
                    EVENT_VERSION, new AccountEventPublisher.EventSource(COHORT_AGGREGATE,
                            state.courseCohortId(), state.organizationId()),
                    new CohortInvitationProgressPayload(state.rosterEntryId(), state.courseCohortId(),
                            "LOCKED", account.getId(), null, now));
            events.publish(topics.identityAuditEvents(), state.rosterEntryId().toString(),
                    TOKEN_LOCKED_EVENT_TYPE, EVENT_VERSION,
                    new AccountEventPublisher.EventSource(COHORT_AGGREGATE, state.courseCohortId(),
                            state.organizationId()),
                    new InvitationTokenLockedPayload(state.rosterEntryId(), state.courseCohortId(),
                            attempts, now));
        });
    }
}
