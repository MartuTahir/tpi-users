package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.ReconcilerProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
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

    /** Stamps when the job gives up on a user. */
    private final Clock clock;

    /** Publishes the directory copy of a student that just became ACTIVE. */
    private final UserUpsertedPublisher userUpserted;

    /**
     * Creates the reconciler.
     * @param userRepository pending students
     * @param invitationCodes code and attempt counter
     * @param rosterClient roster lookup
     * @param mailPublisher queues the activation mail
     * @param txManager one transaction per user
     * @param properties re-check and batch limits
     * @param reconcileClock stamps when the job gives up on a user
     * @param userUpsertedPublisher publishes the directory copy of a student that became ACTIVE
     */
    public PendingCourseReconciler(
            UserRepository userRepository,
            InvitationCodeStore invitationCodes,
            CourseRosterClient rosterClient,
            NotificationEventPublisher mailPublisher,
            PlatformTransactionManager txManager,
            ReconcilerProperties properties,
            @Qualifier("auditClock") Clock reconcileClock,
            UserUpsertedPublisher userUpsertedPublisher) {
        this.users = userRepository;
        this.codes = invitationCodes;
        this.roster = rosterClient;
        this.mails = mailPublisher;
        this.tx = new TransactionTemplate(txManager);
        this.maxAttempts = properties.maxAttempts();
        this.batchSize = properties.batchSize();
        this.clock = reconcileClock;
        this.userUpserted = userUpsertedPublisher;
    }

    /**
     * What one user turned out to be in a tick, which decides how the tick
     * counts it.
     */
    private enum Outcome {
        /** A roster call was made, or a Redis failure stood in for it: counts toward the batch. */
        CHECKED,
        /** Marked as given up, with no call: bounded per tick, see {@link #reconcile()}. */
        GAVE_UP,
        /** Left alone this tick: counts toward nothing. */
        SKIPPED
    }

    /**
     * One pass. Not transactional: the roster call must not hold a connection.
     * Users without a code are given up on without a call
     * ({@code reconcile_given_up_at}), so the query stops returning them from
     * the next tick on; users who spend their last attempt are given up on in
     * that same check. Checks are bounded by {@code batchSize}, and so are the
     * give-ups that need no call: the first tick after a deploy would otherwise
     * mark the whole backlog of expired accounts at once, each with its own
     * transaction and audit row. Users left unmarked by that cap are marked in
     * later ticks and cost only a Redis read meanwhile. Neither give-ups nor
     * skipped users count toward the checks, so a long run of them at the head
     * of the queue cannot starve the users behind them.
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
            int givenUp = 0;
            Instant afterCreatedAt = null;
            UUID afterId = null;
            while (checked < batchSize && !Thread.currentThread().isInterrupted()) {
                List<User> pending = users.findReconcilableByRoleAndStatusAfter(
                        Role.STUDENT, AccountStatus.PENDING_COURSE, afterCreatedAt, afterId, Limit.of(batchSize));
                for (User user : pending) {
                    if (checked >= batchSize) {
                        break;
                    }
                    Outcome outcome = reconcileOne(user, givenUp < batchSize);
                    if (outcome == Outcome.CHECKED) {
                        checked++;
                    } else if (outcome == Outcome.GAVE_UP) {
                        givenUp++;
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
     * <p>
     * Only the instance that holds the LAST attempt decides that the budget is
     * spent, and only from what Courses answered: a definite "not on the roster"
     * (or a lookup that failed, which stays spent) marks the account; an
     * {@code UNAVAILABLE} gives the attempt back and marks nothing. An instance
     * that reserves a value past the budget cannot tell whether that last call
     * is still in flight or already spent, and if it is in flight it may still
     * be refunded, so the overshoot gives its own reservation back and leaves
     * the account alone. Marking on the overshoot would exclude the account for
     * good because of an attempt that is refunded a moment later, which turns a
     * Courses outage, the case the refund exists for, into a permanent give-up.
     *
     * @param user the student waiting in PENDING_COURSE
     * @param mayGiveUp whether this tick still has room to mark a user that needs no call
     * @return how the tick counts this user
     */
    private Outcome reconcileOne(User user, boolean mayGiveUp) {
        try {
            String email = user.getEmail();
            var code = codes.read(email);
            if (code.isEmpty()) {
                // Expired or never saved: no call can ever succeed for this code.
                if (!mayGiveUp) {
                    return Outcome.SKIPPED;
                }
                giveUp(user);
                return Outcome.GAVE_UP;
            }
            OptionalLong reserved = codes.recordAttempt(email);
            if (reserved.isEmpty()) {
                // Redis could not reserve an attempt: no Courses call this tick.
                // It still counts toward the batch, so an outage cannot make the
                // tick walk the whole pending set.
                return Outcome.CHECKED;
            }
            long attempt = reserved.getAsLong();
            if (attempt > maxAttempts) {
                // Past the budget: see above. The refund keeps the counter equal to the
                // attempts really held, so it cannot drift upwards tick after tick.
                codes.refundAttempt(email);
                return Outcome.SKIPPED;
            }
            RosterMembership membership = lookup(user, code.get(), email);
            if (membership == RosterMembership.MEMBER) {
                activate(user);
            } else if (membership == RosterMembership.UNAVAILABLE) {
                // Only a definite answer spends an attempt. UNAVAILABLE means
                // Courses did not answer: keeping it would exhaust the budget
                // during an outage, the very case this job exists to cover.
                codes.refundAttempt(email);
            } else if (attempt == maxAttempts) {
                giveUpAfterLastAttempt(user, email);
            }
            return Outcome.CHECKED;
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            return Outcome.CHECKED;
        }
    }

    /**
     * Asks Courses. A lookup that fails before Courses answers is returned as
     * {@code NOT_MEMBER}: the reserved attempt stays spent, so a user whose
     * lookups keep failing (e.g. a service-token problem) is not retried
     * forever.
     *
     * @param user the student, for the log line
     * @param code the invitation code
     * @param email the student's institutional email
     * @return the answer, or {@code NOT_MEMBER} when the lookup threw
     */
    private RosterMembership lookup(User user, String code, String email) {
        try {
            return roster.check(code, email);
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            return RosterMembership.NOT_MEMBER;
        }
    }

    /**
     * The last attempt was spent: marks the account. If the mark does not
     * stick the attempt is given back, so the next tick reserves the last
     * attempt again and retries; with the counter left at the budget no
     * instance would ever hold the last attempt, and nobody would decide again.
     *
     * @param user the student whose budget just ran out
     * @param email the student's institutional email
     */
    private void giveUpAfterLastAttempt(User user, String email) {
        try {
            giveUp(user);
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_GIVE_UP_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            codes.refundAttempt(email);
        }
    }

    /**
     * Stops re-checking the user, in its own transaction. The account stays
     * PENDING_COURSE: STUDENT_ENROLLED still activates it and is the only thing
     * that does from here on. The audit listener records the change.
     *
     * @param stale the user as read by the scan
     */
    private void giveUp(User stale) {
        tx.executeWithoutResult(status -> users.findByIdAndDeletedAtIsNull(stale.getId()).ifPresent(u -> {
            // Another instance or STUDENT_ENROLLED may have activated it meanwhile.
            if (u.getAccountStatus() == AccountStatus.PENDING_COURSE && u.giveUpReconcile(clock.instant())) {
                users.save(u);
            }
        }));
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
                userUpserted.publish(u);
                mails.send(EmailType.WHITELISTING_RESOLVED, u.getId(), u.getEmail(),
                        Map.of("firstNames", u.getFirstNames()));
            }
        }));
    }
}
