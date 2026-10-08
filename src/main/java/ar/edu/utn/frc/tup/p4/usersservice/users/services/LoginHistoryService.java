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
     * Records a successful login synchronously in a separate transaction and evaluates
     * if the login comes from a new device or location. If so, publishes NEW_DEVICE_LOGIN.
     * Uses REQUIRES_NEW so failures here do not roll back the main login transaction.
     *
     * @param userId the user who logged in
     * @param client where the request came from
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void recordAndPublishIfNew(UUID userId, ClientContext client) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        try {
            GeoLocation place = geo.locate(client.ipAddress());
            String country = place != null && place.country() != null ? place.country() : "Unknown";
            String city = place != null && place.city() != null ? place.city() : "Unknown";

            String agent = truncate(client.userAgent());
            String browserFamily = UserAgentNormalizer.getBrowserFamily(agent);
            String osFamily = UserAgentNormalizer.getOsFamily(agent);

            boolean hasHistory = history.existsByUserIdAndDeletedAtIsNull(userId);
            boolean isNewDevice = hasHistory && agent != null && !history.existsByUserIdAndBrowserFamilyAndOsFamilyAndDeletedAtIsNull(userId, browserFamily, osFamily);
            boolean isNewLocation = hasHistory && place != null && place.country() != null && !history.existsByUserIdAndCountryAndCityAndDeletedAtIsNull(userId, country, city);

            LoginHistory row = LoginHistory.create(userId, Instant.now(), client.ipAddress(), agent, country, city, browserFamily, osFamily);
            history.save(row);

            if (hasHistory && (isNewDevice || isNewLocation)) {
                events.publish(topics.usersEvents(), userId.toString(), "NEW_DEVICE_LOGIN", 1,
                        "user", userId,
                        new NewDeviceLoginPayload(userId.toString(), Instant.now().toString(),
                                agent, country, city));
            }
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_HISTORY_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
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
