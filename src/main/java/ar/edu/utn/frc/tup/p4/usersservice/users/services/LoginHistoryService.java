package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.NewDeviceLoginPayload;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * HU #4068 &amp; HU #4076 - records each successful login and publishes
 * {@code NEW_DEVICE_LOGIN} when a user with prior history signs in from an
 * unseen device or place. IP and location are sensitive, so nothing here logs
 * them.
 */
@SuppressWarnings("PMD.CommentSize")
@Service
public class LoginHistoryService {

    /** Logger; never receives an IP or user agent. */
    private static final Logger LOG = LoggerFactory.getLogger(LoginHistoryService.class);

    /** Largest page the caller may request. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Stores the history rows. */
    private final LoginHistoryRepository history;

    /** Derives an approximate place from the IP. */
    private final GeoLocator geo;

    /** Resolves a user, so an unknown id is rejected instead of read as "no logins". */
    private final UserRepository users;

    /** Writes the {@code NEW_DEVICE_LOGIN} event to the transactional outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue: tells which topic the login events go to. */
    private final KafkaTopicsProperties topics;

    /** Runs post-commit history and outbox writes in isolated transactions. */
    private final TransactionTemplate requiresNewTx;

    /** Retention exposed to the caller as retention_days (#131). */
    private final LoginHistoryProperties properties;

    /**
     * Creates the service wired with a transaction manager for post-commit writes.
     *
     * @param historyRepository login history repository
     * @param geoLocator IP-to-place lookup
     * @param userRepository user lookup, used to resolve the ADMIN query target
     * @param eventPublisher writes the new-device event to the outbox (HU #4076)
     * @param kafkaTopicsProperties the topic catalogue
     * @param transactionManager opens isolated transactions after the login commits
     * @param historyProperties retention policy
     */
    @Autowired
    public LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                               UserRepository userRepository, AccountEventPublisher eventPublisher,
                               KafkaTopicsProperties kafkaTopicsProperties,
                               PlatformTransactionManager transactionManager,
                               LoginHistoryProperties historyProperties) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.users = userRepository;
        this.events = eventPublisher;
        this.topics = kafkaTopicsProperties;
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = template;
        } else {
            this.requiresNewTx = null;
        }
        this.properties = historyProperties;
    }

    /**
     * Package-private constructor for unit tests without a transaction manager.
     *
     * @param historyRepository login history repository
     * @param geoLocator IP-to-place lookup
     * @param userRepository user lookup
     * @param eventPublisher outbox publisher
     * @param kafkaTopicsProperties the topic catalogue
     */
    LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                        UserRepository userRepository, AccountEventPublisher eventPublisher,
                        KafkaTopicsProperties kafkaTopicsProperties,
                        LoginHistoryProperties historyProperties) {
        this(historyRepository, geoLocator, userRepository, eventPublisher,
                kafkaTopicsProperties, null, historyProperties);
    }

    /**
     * Schedules the new-device check and history insert to run synchronously on
     * the calling thread right after the login transaction commits. If the login
     * rolls back (for instance when session persistence fails), nothing is
     * written or published. When called outside a transaction (unit tests),
     * executes immediately.
     *
     * @param userId the user who logged in
     * @param client where the request came from
     */
    public void recordAndPublishIfNew(UUID userId, ClientContext client) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    recordAndPublishAfterCommit(userId, client);
                }
            });
            return;
        }
        recordAndPublishAfterCommit(userId, client);
    }

    private void recordAndPublishAfterCommit(UUID userId, ClientContext client) {
        try {
            GeoLocation place = locateSafely(client.ipAddress());
            String country = place.country();
            String city = place.city();
            String agent = truncate(client.userAgent());
            String browserFamily = UserAgentNormalizer.getBrowserFamily(agent);
            String osFamily = UserAgentNormalizer.getOsFamily(agent);

            runInNewTransaction(() -> {
                publishIfNew(userId, agent, browserFamily, osFamily, country, city);
                LoginHistory row = LoginHistory.create(
                        userId, Instant.now(), client.ipAddress(), agent, country, city);
                history.save(row);
            });
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_HISTORY_AND_EVENT_NOT_RECORDED userId={} cause={}",
                    userId, failure.getClass().getSimpleName());
        }
    }

    private void publishIfNew(UUID userId, String agent, String browserFamily,
                              String osFamily, String country, String city) {
        // Concurrency: two simultaneous new-device logins will both see "new" and publish twice.
        // Two simultaneous first logins will both see zero history and stay silent. Acceptable.
        if (!history.existsByUserIdAndDeletedAtIsNull(userId)) {
            return;
        }
        boolean isNewDevice = agent != null
                && !history.existsByUserIdAndDevice(userId, browserFamily, osFamily, agent);
        boolean isNewLocation = country != null
                && !history.existsByUserIdAndPlace(userId, country, city);
        if (isNewDevice || isNewLocation) {
            events.publish(topics.usersEvents(), userId.toString(), "NEW_DEVICE_LOGIN", 1,
                    "user", userId,
                    new NewDeviceLoginPayload(userId.toString(), Instant.now().toString(),
                            agent, country, city));
        }
    }

    private GeoLocation locateSafely(String ipAddress) {
        try {
            GeoLocation located = geo.locate(ipAddress);
            return located != null ? located : GeoLocation.UNKNOWN;
        } catch (RuntimeException failure) {
            LOG.warn("GEO_LOOKUP_FAILED cause={}", failure.getClass().getSimpleName());
            return GeoLocation.UNKNOWN;
        }
    }

    private void runInNewTransaction(Runnable action) {
        if (requiresNewTx == null) {
            action.run();
            return;
        }
        requiresNewTx.executeWithoutResult(status -> action.run());
    }

    /**
     * Cuts the agent to the stored column size, so a login that stored a cut
     * value is compared against that same cut value and does not read as a new
     * device on every following login.
     *
     * @param userAgent the raw agent, or {@code null}
     * @return the agent cut to {@link LoginHistory#USER_AGENT_MAX_LENGTH}, or {@code null}
     */
    private static String truncate(String userAgent) {
        if (userAgent == null || userAgent.length() <= LoginHistory.USER_AGENT_MAX_LENGTH) {
            return userAgent;
        }
        return userAgent.substring(0, LoginHistory.USER_AGENT_MAX_LENGTH);
    }

    /**
     * A user's login history, newest first.
     *
     * @param userId the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistory(UUID userId, int page, int size) {
        if (page < 0) {
            throw ApiException.validation("Page must be zero or greater.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.validation("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        if ((long) page * size > Integer.MAX_VALUE) {
            throw ApiException.validation("Requested page is out of range.");
        }
        Page<LoginHistory> result = history.findByUserIdAndDeletedAtIsNull(
                userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "loggedInAt", "id")));
        if (page > 0 && page >= result.getTotalPages()) {
            throw ApiException.validation("Requested page is out of range.");
        }
        List<AccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new AccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getIpAddress(), row.getUserAgent(),
                        row.getCountry(), row.getCity()))
                .toList();
        return new AccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    /**
     * A user's login history, newest first, after resolving that the user
     * exists. An unknown or deleted id is rejected instead of reading as "no
     * logins", matching how every other {@code /{id}} endpoint resolves its
     * target.
     *
     * @param id the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistoryOf(UUID id, int page, int size) {
        users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        return getHistory(id, page, size);
    }
}
