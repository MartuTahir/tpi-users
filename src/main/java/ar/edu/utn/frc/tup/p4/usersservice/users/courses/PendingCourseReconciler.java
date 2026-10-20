package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.ReconcilerProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Re-checks the roster for students stuck in PENDING_COURSE and activates the
 * ones Courses now lists. Covers a roster uploaded after sign-up and a Courses
 * that was down at activation time. Never throws out of the job.
 */
@SuppressWarnings("PMD.CommentSize") // one @param per constructor argument
@Component
@ConditionalOnProperty(
        prefix = "users.courses",
        name = "reconcile-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class PendingCourseReconciler {

    /** Logs failures by user id only, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(PendingCourseReconciler.class);

    /** Pending students, oldest first. */
    private final UserRepository users;

    /** Reads the invitation code and counts attempts. */
    private final InvitationCodeStore codes;

    /** Asks Courses whether the email is on the roster. */
    private final CourseRosterClient roster;

    /** Queues the activation mail. */
    private final NotificationEventPublisher mails;

    /** One transaction per user. */
    private final TransactionTemplate tx;

    /** Re-checks per user before the job gives up on them. */
    private final int maxAttempts;

    /** Max users re-checked per tick. */
    private final int batchSize;

    /**
     * Creates the reconciler.
     * @param userRepository pending students
     * @param invitationCodes code and attempt counter
     * @param rosterClient roster lookup
     * @param mailPublisher queues the activation mail
     * @param txManager one transaction per user
     * @param properties re-check and batch limits
     */
    public PendingCourseReconciler(
            UserRepository userRepository,
            InvitationCodeStore invitationCodes,
            CourseRosterClient rosterClient,
            NotificationEventPublisher mailPublisher,
            PlatformTransactionManager txManager,
            ReconcilerProperties properties) {
        this.users = userRepository;
        this.codes = invitationCodes;
        this.roster = rosterClient;
        this.mails = mailPublisher;
        this.tx = new TransactionTemplate(txManager);
        this.maxAttempts = properties.maxAttempts();
        this.batchSize = properties.batchSize();
    }

    /**
     * One pass. Not transactional: the roster call must not hold a connection.
     * Users out of attempts or without a code are skipped without a call, so
     * batches are scanned until {@code batchSize} users were actually checked.
     * <p>
     * The scan moves on a cursor (creation time and id of the last user seen) and
     * not on an offset: a user activated during the tick leaves the pending set,
     * and an offset would then shift every later batch and skip people.
     * <p>
     * Runs on Spring's shared task scheduler, the same one the outbox poller
     * uses. The scheduler pool ({@code spring.task.scheduling.pool.size}) must
     * therefore be at least 2: a tick of up to {@code batchSize} roster calls,
     * each up to the Courses timeout, would otherwise starve the poller and
     * hold back mails and events.
     */
    @Scheduled(fixedDelayString = "${users.courses.reconcile-delay:PT5M}")
    public void reconcile() {
        try {
            int checked = 0;
            Instant afterCreatedAt = null;
            UUID afterId = null;
            while (checked < batchSize && !Thread.currentThread().isInterrupted()) {
                List<User> pending = users.findActiveByRoleAndStatusAfter(
                        Role.STUDENT, AccountStatus.PENDING_COURSE, afterCreatedAt, afterId, Limit.of(batchSize));
                for (User user : pending) {
                    if (checked < batchSize && reconcileOne(user)) {
                        checked++;
                    }
                }
                if (pending.size() < batchSize) {
                    return;
                }
                User last = pending.getLast();
                afterCreatedAt = last.getCreatedAt();
                afterId = last.getId();
            }
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_FAILED cause={}", e.getClass().getSimpleName());
        }
    }

    /**
     * Checks one user against the roster. The attempt is reserved BEFORE the
     * call with an atomic increment, and Courses is called only when that
     * reservation is within {@code maxAttempts}: two instances can no longer
     * both pass a read-then-check and spend the last attempt twice.
     *
     * @param user the student waiting in PENDING_COURSE
     * @return true when a roster call was made (or attempted) for this user
     */
    private boolean reconcileOne(User user) {
        try {
            String email = user.getEmail();
            var code = codes.read(email);
            if (code.isEmpty()) {
                return false;
            }
            OptionalLong attempt = codes.recordAttempt(email);
            if (attempt.isEmpty()) {
                // Redis could not reserve an attempt: no Courses call this tick.
                // It still counts toward the batch, so an outage cannot make the
                // tick walk the whole pending set.
                return true;
            }
            if (attempt.getAsLong() > maxAttempts) {
                return false;
            }
            RosterMembership membership;
            try {
                membership = roster.check(code.get(), email);
            } catch (RuntimeException e) {
                LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                        user.getId(), e.getClass().getSimpleName());
                // The lookup failed before Courses answered. The reserved attempt
                // stays spent so a user whose lookups keep failing (e.g. a
                // service-token problem) is not retried forever.
                return true;
            }
            if (membership == RosterMembership.MEMBER) {
                activate(user);
            } else if (membership == RosterMembership.UNAVAILABLE) {
                // Only a definite answer spends an attempt. UNAVAILABLE means
                // Courses did not answer: keeping it would exhaust the budget
                // during an outage, the very case this job exists to cover.
                codes.refundAttempt(email);
            }
            return true;
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            return true;
        }
    }

    /**
     * Reloads in its own transaction; another instance may have won.
     *
     * @param stale the user as read before the roster call
     */
    private void activate(User stale) {
        tx.executeWithoutResult(status -> users.findByIdAndDeletedAtIsNull(stale.getId()).ifPresent(u -> {
            if (u.activateAfterCourseValidation()) {
                users.save(u);
                mails.send(EmailType.WHITELISTING_RESOLVED, u.getId(), u.getEmail(),
                        Map.of("firstNames", u.getFirstNames()));
            }
        }));
    }
}
