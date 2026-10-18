package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionEnforcementReachedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionPublishedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

/**
 * Decides which {@link TermsVersion} is ACTIVE and emits the two DEC-T15
 * domain events. Naturally tolerant of downtime: a simple poll with no state
 * to recover, so a missed tick is just caught by the next one. The TERMS gate
 * (B4) never waits on this job: it compares {@code now} against the ACTIVE
 * version's {@code enforcementDate} on every request.
 */
@Component
@ConditionalOnProperty(prefix = "users.terms", name = "activation-job-enabled",
        havingValue = "true", matchIfMissing = true)
// One @param per constructor collaborator exceeds PMD's 6-line CommentSize cap below.
@SuppressWarnings("PMD.CommentSize")
public class TermsVersionActivationJob {

    /** Logs failed cycles; never throws out of the job. */
    private static final Logger LOG = LoggerFactory.getLogger(TermsVersionActivationJob.class);

    /** Aggregate type used on the published events. */
    private static final String AGGREGATE_TYPE = "terms_version";

    /** Persistence for the version rows. */
    private final TermsVersionRepository versions;

    /** Promotes pre-accepted users once their version goes ACTIVE. */
    private final UserRepository users;

    /** Logs the ACCEPTED event for each pre-acceptance promoted into a real one. */
    private final TermsAcceptanceRepository acceptances;

    /** Writes the domain events to the outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /** One transaction per tick. */
    private final TransactionTemplate tx;

    /** Clock used for every "now" comparison, for testability. */
    private final Clock clock;

    /**
     * @param versionRepository persistence for the version rows
     * @param userRepository promotes pre-accepted users once their version goes ACTIVE
     * @param acceptanceRepository logs the ACCEPTED event for each promotion
     * @param eventPublisher writes the domain events to the outbox
     * @param topicProperties topic catalogue
     * @param transactionManager one transaction per tick
     * @param systemClock clock used for every "now" comparison
     */
    public TermsVersionActivationJob(TermsVersionRepository versionRepository,
                                     UserRepository userRepository,
                                     TermsAcceptanceRepository acceptanceRepository,
                                     AccountEventPublisher eventPublisher,
                                     KafkaTopicsProperties topicProperties,
                                     PlatformTransactionManager transactionManager,
                                     Clock systemClock) {
        this.versions = versionRepository;
        this.users = userRepository;
        this.acceptances = acceptanceRepository;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = systemClock;
    }

    /**
     * One tick: promotes a due SCHEDULED version, then checks the (possibly
     * just-promoted) ACTIVE version's enforcement date.
     */
    @Scheduled(fixedDelayString = "${users.terms.activation-polling-delay:PT1M}")
    public void run() {
        try {
            promoteScheduledIfDue();
        } catch (RuntimeException e) {
            LOG.warn("TERMS_VERSION_ACTIVATION_FAILED", e);
        }
        try {
            publishEnforcementReachedIfDue();
        } catch (RuntimeException e) {
            LOG.warn("TERMS_VERSION_ENFORCEMENT_NOTIFICATION_FAILED", e);
        }
    }

    private void promoteScheduledIfDue() {
        tx.executeWithoutResult(status -> {
            Instant now = clock.instant();
            List<TermsVersion> liveNow = versions.findByStatusInForUpdate(
                    EnumSet.of(TermsVersionStatus.ACTIVE, TermsVersionStatus.SCHEDULED));

            Optional<TermsVersion> due = liveNow.stream()
                    .filter(v -> v.getStatus() == TermsVersionStatus.SCHEDULED)
                    .filter(v -> !v.getEffectiveFrom().isAfter(now))
                    .findFirst();
            if (due.isEmpty()) {
                return;
            }

            liveNow.stream()
                    .filter(v -> v.getStatus() == TermsVersionStatus.ACTIVE)
                    .forEach(previous -> previous.retire(now));

            TermsVersion activated = due.get();
            activated.activate();
            promotePreAcceptances(activated.getVersionCode(), now);

            events.publish(topics.usersEvents(), activated.getId().toString(), "TERMS_VERSION_PUBLISHED", 1,
                    AGGREGATE_TYPE, activated.getId(),
                    TermsVersionPublishedPayload.of(
                            activated.getVersionCode(), activated.getEffectiveFrom(), activated.getEnforcementDate()));
        });
    }

    /**
     * Carries a user's early acceptance of {@code versionCode} (DEC-T01) over
     * into their real acceptance now that the version is ACTIVE. Each
     * promotion logs its own ACCEPTED event (DEC-T13/T17): the one logged at
     * pre-accept time only ever covered the pre-acceptance itself.
     *
     * @param versionCode the version that just went ACTIVE
     * @param when the activation instant, recorded as the acceptance time
     */
    // DEC-T21: deliberately per-entity, not a bulk UPDATE - users_audit is
    // populated by a Hibernate entity-level listener a bulk UPDATE never triggers.
    private void promotePreAcceptances(String versionCode, Instant when) {
        List<User> preAccepted = users.findByPreAcceptedTermsVersionAndDeletedAtIsNull(versionCode);
        preAccepted.forEach(u -> u.promotePreAcceptanceIfMatches(versionCode, when));
        users.saveAll(preAccepted);
        acceptances.saveAll(preAccepted.stream()
                .map(u -> TermsAcceptance.accepted(u.getId(), versionCode, when))
                .toList());
    }

    private void publishEnforcementReachedIfDue() {
        tx.executeWithoutResult(status -> {
            Instant now = clock.instant();
            versions.findByStatusInForUpdate(EnumSet.of(TermsVersionStatus.ACTIVE)).stream()
                    .filter(v -> v.getEnforcementDate() != null)
                    .filter(v -> !v.getEnforcementDate().isAfter(now))
                    .filter(v -> v.getEnforcementNotifiedAt() == null)
                    .findFirst()
                    .ifPresent(active -> {
                        active.markEnforcementNotified(now);
                        events.publish(topics.usersEvents(), active.getId().toString(),
                                "TERMS_VERSION_ENFORCEMENT_REACHED", 1, AGGREGATE_TYPE, active.getId(),
                                new TermsVersionEnforcementReachedPayload(
                                        active.getVersionCode(), active.getEnforcementDate()));
                    });
        });
    }
}
