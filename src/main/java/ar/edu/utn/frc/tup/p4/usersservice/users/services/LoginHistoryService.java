package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryExecutorConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.NewDeviceLoginPayload;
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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * HU #4068 - the access history of a user: every successful login, written
 * off the login thread. IP and location are sensitive, so nothing here logs
 * them.
 */
// recordAsync() explains the after-commit hand-off; that exceeds PMD's CommentSize cap.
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

    /** Runs the writes away from the login thread. */
    private final Executor executor;

    /** Resolves a user, so an unknown id is rejected instead of read as "no logins". */
    private final UserRepository users;

    /** Writes the {@code NEW_DEVICE_LOGIN} event to the transactional outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue: tells which topic the login events go to. */
    private final KafkaTopicsProperties topics;

    /**
     * @param historyRepository login history repository
     * @param geoLocator IP-to-place lookup
     * @param historyExecutor pool the history writes run on
     * @param userRepository user lookup, used to resolve the ADMIN query target
     * @param eventPublisher writes the new-device event to the outbox (HU #4076)
     * @param kafkaTopicsProperties the topic catalogue
     */
    public LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                               @Qualifier(LoginHistoryExecutorConfig.LOGIN_HISTORY_EXECUTOR) Executor historyExecutor,
                               UserRepository userRepository, AccountEventPublisher eventPublisher,
                               KafkaTopicsProperties kafkaTopicsProperties) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.executor = historyExecutor;
        this.users = userRepository;
        this.events = eventPublisher;
        this.topics = kafkaTopicsProperties;
    }

    /**
     * Records a successful login without making the caller wait: the write is
     * queued, and only starts once the surrounding transaction (if any)
     * commits, so a login that rolls back leaves no trace. Never throws.
     * A login with no known IP is skipped: a row without an address is noise.
     *
     * @param userId the user who logged in
     * @param client where the request came from
     */
    public void recordAsync(UUID userId, ClientContext client) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        Instant at = Instant.now();
        Runnable write = () -> write(userId, at, client);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(userId, write);
                }
            });
        } else {
            submit(userId, write);
        }
    }

    private void submit(UUID userId, Runnable write) {
        try {
            executor.execute(write);
        } catch (RejectedExecutionException saturated) {
            // The queue is full: dropping a history row is better than slowing a login.
            LOG.warn("LOGIN_HISTORY_DROPPED userId={} cause=queue-full", userId);
        }
    }

    private void write(UUID userId, Instant at, ClientContext client) {
        try {
            GeoLocation place = geo.locate(client.ipAddress());
            history.save(LoginHistory.create(userId, at, client.ipAddress(), client.userAgent(),
                    place.country(), place.city()));
        } catch (RuntimeException failure) {
            // The IP is sensitive: only the exception type is logged.
            LOG.warn("LOGIN_HISTORY_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    /**
     * HU #4076 - publishes {@code NEW_DEVICE_LOGIN} when this login comes from a
     * device or a place the account never used before. Must run inside the
     * login's transaction: the outbox row is written atomically with the login,
     * so an event can never describe a login that rolled back.
     *
     * <p>Two facts decide it - the device (the raw {@code User-Agent}) and the
     * place (country + city derived from the IP). It publishes when EITHER is
     * unseen. A missing IP, a missing agent or an unknown place is not a signal
     * of "new": with no location data (no geo database loaded) judging on the
     * place alone would alert on every single login, so the decision falls back
     * to the device.
     *
     * <p>The current login is naturally excluded: its history row is written
     * after commit ({@link #recordAsync}), so it is not visible here yet.
     *
     * @param userId the user who just completed a login
     * @param client where the request came from; no IP means nothing is judged
     */
    public void publishNewDeviceLoginIfNew(UUID userId, ClientContext client) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        GeoLocation place = geo.locate(client.ipAddress());
        String agent = truncate(client.userAgent());
        List<LoginHistory> previous = history.findByUserIdAndDeletedAtIsNull(userId);
        if (!isNewDevice(previous, agent) && !isNewLocation(previous, place)) {
            return;
        }
        events.publish(topics.usersEvents(), userId.toString(), "NEW_DEVICE_LOGIN", 1,
                "user", userId,
                new NewDeviceLoginPayload(userId.toString(), Instant.now().toString(),
                        agent, place.country(), place.city()));
    }

    /**
     * A device is new when the agent is present and no active row carries it.
     * A client that sent no agent is not evidence of a new device.
     *
     * @param previous the user's active login rows
     * @param userAgent the agent of this login, already truncated
     * @return {@code true} when the agent was never seen
     */
    private static boolean isNewDevice(List<LoginHistory> previous, String userAgent) {
        return userAgent != null && previous.stream().noneMatch(row -> userAgent.equals(row.getUserAgent()));
    }

    /**
     * A place is new when country and city are known and no active row matches
     * both. An unknown country means "cannot tell", never "new": otherwise a
     * deployment without the geo database would publish on every login.
     *
     * @param previous the user's active login rows
     * @param place the place derived for this login
     * @return {@code true} when the place was never seen
     */
    private static boolean isNewLocation(List<LoginHistory> previous, GeoLocation place) {
        return place.country() != null && previous.stream().noneMatch(row ->
                place.country().equals(row.getCountry()) && Objects.equals(place.city(), row.getCity()));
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
                result.getTotalElements(), result.getTotalPages());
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
