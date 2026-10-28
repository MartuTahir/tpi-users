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
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Re-checks the roster for students stuck in PENDING_COURSE and activates the
 * ones Courses now lists. Covers a roster uploaded after sign-up and a Courses
 * outage during activation. Never throws out of the scheduled job.
 */
@SuppressWarnings("PMD.CommentSize") // one @param per constructor argument
@Component
@ConditionalOnProperty(prefix = "users.courses", name = "reconcile-enabled", havingValue = "true", matchIfMissing = true)
public class PendingCourseReconciler {

    /** Logs failures by user id only, never the email. */
    private static final Logger LOG = LoggerFactory.getLogger(PendingCourseReconciler.class);

    /** Pending students, oldest first. */
    private final UserRepository users;
    /** Reads organization-scoped invitation codes and reserves attempts. */
    private final InvitationCodeStore codes;
    /** Asks Courses whether the email is on the roster. */
    private final CourseRosterClient roster;
    /** Queues the activation mail. */
    private final NotificationEventPublisher mails;
    /** One transaction per user. */
    private final TransactionTemplate tx;
    /** Re-checks per user before the job gives up on them. */
    private final int maxAttempts;
    /** Max users checked and max users given up per tick. */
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

    /** Determines how a user contributes to this tick's bounded work. */
    private enum Outcome {
        /** A call was made or Redis could not reserve one; counts toward batch size. */
        CHECKED,
        /** Given up without a roster call. */
        GAVE_UP,
        /** Left alone this tick; counts toward neither limit. */
        SKIPPED
    }

    /**
     * One pass, without a transaction around the Courses call. Atomic Redis
     * reservations prevent parallel instances spending the last attempt twice.
     * Accounts with expired codes or a spent final attempt are marked
     * {@code reconcile_given_up_at}; each tick bounds both checks and give-ups.
     * The cursor avoids skipping users whose status changes during the scan.
     * The shared scheduler pool must remain at least two threads so long roster
     * calls cannot starve the outbox poller.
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
     * Reserves an attempt before calling Courses; a failed lookup remains spent,
     * while an unavailable response refunds it. Give-up markers only follow a
     * definitive final result or a missing/expired invitation code.
     * @param user the student waiting in PENDING_COURSE
     * @param mayGiveUp whether this tick still has room to mark a user without a call
     * @return how the tick counts this user
     */
    private Outcome reconcileOne(User user, boolean mayGiveUp) {
        String email = user.getEmail();
        UUID organizationId = user.getOrganizationId();
        try {
            var code = codes.read(organizationId, email);
            if (code.isEmpty()) {
                if (!mayGiveUp) {
                    return Outcome.SKIPPED;
                }
                giveUp(user);
                return Outcome.GAVE_UP;
            }
            OptionalLong reserved = codes.recordAttempt(organizationId, email);
            if (reserved.isEmpty()) {
                return Outcome.CHECKED;
            }
            long attempt = reserved.getAsLong();
            if (attempt > maxAttempts) {
                codes.refundAttempt(organizationId, email);
                return Outcome.SKIPPED;
            }

            RosterMembership membership = lookup(user, code.get(), email, organizationId);
            if (membership == RosterMembership.MEMBER) {
                activate(user);
            } else if (membership == RosterMembership.UNAVAILABLE) {
                codes.refundAttempt(organizationId, email);
            } else if (attempt == maxAttempts) {
                giveUpAfterLastAttempt(user, email, organizationId);
            }
            return Outcome.CHECKED;
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            return Outcome.CHECKED;
        }
    }

    /**
     * Converts roster errors to a spent, definite negative lookup.
     * @param user account being checked
     * @param code enrollment code
     * @param email account address
     * @param organizationId organization scope
     * @return roster membership, treating errors as a definite negative lookup
     */
    private RosterMembership lookup(User user, String code, String email, UUID organizationId) {
        try {
            CourseRosterCheck result = roster.checkScoped(code, email, organizationId);
            UUID sourceOrganizationId = roster.resolveRequestOrganization(result.organizationId(), organizationId);
            return Objects.equals(organizationId, sourceOrganizationId)
                    ? result.membership() : RosterMembership.NOT_MEMBER;
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_RECONCILE_USER_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            return RosterMembership.NOT_MEMBER;
        }
    }

    /**
     * Gives back the final attempt if persisting the give-up marker failed.
     * @param user account that reached its last check
     * @param email account address
     * @param organizationId organization scope
     */
    private void giveUpAfterLastAttempt(User user, String email, UUID organizationId) {
        try {
            giveUp(user);
        } catch (RuntimeException e) {
            LOG.warn("PENDING_COURSE_GIVE_UP_FAILED userId={} cause={}",
                    user.getId(), e.getClass().getSimpleName());
            codes.refundAttempt(organizationId, email);
        }
    }

    /**
     * Marks the account in its own transaction; the normal enrollment event can still activate it.
     * @param stale account snapshot to reload
     */
    private void giveUp(User stale) {
        tx.executeWithoutResult(status -> users.findByIdAndDeletedAtIsNull(stale.getId()).ifPresent(u -> {
            if (u.getAccountStatus() == AccountStatus.PENDING_COURSE && u.giveUpReconcile(clock.instant())) {
                users.save(u);
            }
        }));
    }

    /**
     * Reloads in its own transaction; another instance may have won.
     * @param stale account snapshot to reload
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
