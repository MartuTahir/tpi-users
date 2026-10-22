package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Writes what a person does with their terms acceptance, in both places that keep it: their own
 * history (DEC-T13), which they read in the profile, and the audit log admins read. Call it in the
 * transaction that changes the account, so both exist together or not at all.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TermsAcceptanceRecorder {

    /** The person's own history. */
    private final TermsAcceptanceRepository acceptances;

    /** The log admins read. */
    private final TermsAuditRecorder audit;

    /** Stamps "when". */
    private final Clock clock;

    /**
     * @param acceptanceRepository the person's own history
     * @param auditRecorder the log admins read
     * @param systemClock stamps "when"
     */
    public TermsAcceptanceRecorder(TermsAcceptanceRepository acceptanceRepository,
                                   TermsAuditRecorder auditRecorder, Clock systemClock) {
        this.acceptances = acceptanceRepository;
        this.audit = auditRecorder;
        this.clock = systemClock;
    }

    /**
     * Logs the acceptance a new account carries, at the instant the account
     * recorded it. An account with no accepted version logs nothing (DEC-T08).
     *
     * @param user the account just created, holding its accepted version
     */
    public void recordSignUp(User user) {
        String versionCode = user.getAcceptedTermsVersion();
        if (versionCode == null) {
            return;
        }
        acceptances.save(TermsAcceptance.accepted(user.getId(), versionCode, user.getTermsAcceptedAt()));
        audit.byUser(TermsAuditAction.ACCEPTED, user.getId(), versionCode, "sign-up");
    }

    /**
     * @param userId the person who accepted
     * @param versionCode the version accepted
     * @param early whether it was a still-scheduled version, accepted ahead of its date
     */
    public void accepted(UUID userId, String versionCode, boolean early) {
        acceptances.save(TermsAcceptance.accepted(userId, versionCode, clock.instant()));
        audit.byUser(early ? TermsAuditAction.ACCEPTED_EARLY : TermsAuditAction.ACCEPTED, userId, versionCode, null);
    }

    /**
     * @param userId the person who withdrew their acceptance
     * @param versionCode the version it was of
     */
    public void revoked(UUID userId, String versionCode) {
        acceptances.save(TermsAcceptance.revoked(userId, versionCode, clock.instant()));
        audit.byUser(TermsAuditAction.REVOKED, userId, versionCode, null);
    }

    /**
     * @param userId the person who withdrew an early acceptance
     * @param versionCode the still-scheduled version it was of
     */
    public void earlyWithdrawn(UUID userId, String versionCode) {
        acceptances.save(TermsAcceptance.revoked(userId, versionCode, clock.instant()));
        audit.byUser(TermsAuditAction.EARLY_ACCEPTANCE_WITHDRAWN, userId, versionCode, null);
    }

    /**
     * The launch of a version was cancelled: whoever had accepted it early is told in their history that
     * the acceptance no longer counts, so a version they accept again later is not read as accepted twice.
     *
     * @param preAccepted the people whose early acceptance of {@code versionCode} was cleared
     * @param versionCode the version whose launch was cancelled
     */
    public void voided(Collection<User> preAccepted, String versionCode) {
        Instant now = clock.instant();
        acceptances.saveAll(preAccepted.stream()
                .map(user -> TermsAcceptance.cancelled(user.getId(), versionCode, now)).toList());
        for (User user : preAccepted) {
            audit.recordForUser(TermsAuditAction.EARLY_ACCEPTANCE_VOIDED, user.getId(), versionCode, null);
        }
    }

    /**
     * @param userId the person who declined the terms at the gate
     * @param versionCode the version they were asked to accept, or {@code null}
     */
    public void rejected(UUID userId, String versionCode) {
        audit.byUser(TermsAuditAction.REJECTED, userId, versionCode, null);
    }

    /**
     * @param userId the person whose history is read
     * @param pageable paging parameters
     * @return a page of that person's own events, newest first
     */
    public Page<TermsAcceptance> history(UUID userId, Pageable pageable) {
        return acceptances.findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(userId, pageable);
    }
}
