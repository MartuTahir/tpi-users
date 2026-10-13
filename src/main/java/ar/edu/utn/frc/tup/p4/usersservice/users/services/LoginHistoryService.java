package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Map;
import java.util.UUID;

/**
 * HU #4068 - the access history of a user: every successful login. HU #4076 adds
 * the new-device/new-place alert. IP and location are sensitive, so nothing here
 * logs them.
 */
// recordLoginHistory() explains the transaction boundary and the outbox write;
// that exceeds PMD's CommentSize cap.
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

    /** Writes the new-device alert to the outbox. */
    private final NotificationEventPublisher notifications;

    /** Retention exposed to the caller as retention_days (#131) and the alert switch. */
    private final LoginHistoryProperties properties;

    /** Runs the post-commit history/alert work in its own transaction. */
    private final TransactionTemplate requiresNew;

    /**
     * @param historyRepository login history repository
     * @param geoLocator IP-to-place lookup
     * @param userRepository user lookup, used to resolve the ADMIN query target
     * @param notificationEventPublisher writes the new-device alert to the outbox
     * @param historyProperties retention policy and alert switch
     * @param transactionManager opens the post-commit transaction for the history work
     */
    public LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                               UserRepository userRepository,
                               NotificationEventPublisher notificationEventPublisher,
                               LoginHistoryProperties historyProperties,
                               PlatformTransactionManager transactionManager) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.users = userRepository;
        this.notifications = notificationEventPublisher;
        this.properties = historyProperties;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records a successful login, and its new-device/new-place alert, without
     * ever failing the login. The work runs after the caller's transaction
     * commits (or inline when there is none) inside its own {@code REQUIRES_NEW}
     * transaction, wrapped so any failure - including a failing outbox write -
     * is logged and never reaches the login: the second factor is already
     * consumed when this is called and a secondary alert feature must not
     * block it. A login with no known IP is skipped: a row without an address
     * is noise.
     *
     * @param userId the user who logged in
     * @param client where the request came from; no IP means nothing is recorded
     * @param policy whether to evaluate a new device/place or only record history
     */
    public void recordLoginHistory(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runInNewTransaction(userId, client, policy);
                }
            });
        } else {
            runInline(userId, client, policy);
        }
    }

    private void runInNewTransaction(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        try {
            requiresNew.execute(status -> {
                recordAndPublish(userId, client, policy);
                return null;
            });
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_HISTORY_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    private void runInline(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        try {
            recordAndPublish(userId, client, policy);
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_HISTORY_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    private void recordAndPublish(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        GeoLocation place = locateSafely(client.ipAddress());
        String country = place.country();
        String city = place.city();
        String agent = truncate(client.userAgent());
        String browserFamily = UserAgentNormalizer.getBrowserFamily(agent);
        String osFamily = UserAgentNormalizer.getOsFamily(agent);
        Instant at = Instant.now();

        boolean isNew = evaluateIfNew(userId, browserFamily, osFamily, country, city);

        history.save(LoginHistory.create(userId, at, client.ipAddress(), agent, country, city));

        if (policy == LoginAlertPolicy.NOTIFY_IF_NEW && isNew && properties.alertsEnabled()) {
            publishAlert(userId, at, browserFamily, osFamily, country, city);
        }
    }

    /**
     * Whether this login is from a device or place the user has not used inside
     * the retention window. A user with no history at all gets a silent
     * baseline: the first login ever is never an alert. Rows written before the
     * families existed are backfilled by the V102 migration, so the family
     * comparison always applies.
     *
     * @param userId the user who logged in
     * @param browserFamily the parsed browser family
     * @param osFamily the parsed OS family
     * @param country the parsed country, or {@code null}
     * @param city the parsed city, or {@code null}
     * @return {@code true} when the device or the place is new
     */
    private boolean evaluateIfNew(UUID userId, String browserFamily, String osFamily,
                                  String country, String city) {
        if (!history.existsByUserIdAndDeletedAtIsNull(userId)) {
            return false; // first login ever, silent baseline
        }
        boolean isNewDevice = browserFamily != null
                && !history.existsByUserIdAndDevice(userId, browserFamily, osFamily);
        return isNewDevice || (country != null && !history.existsByUserIdAndPlace(userId, country, city));
    }

    private void publishAlert(UUID userId, Instant at, String browserFamily, String osFamily,
                              String country, String city) {
        String location = country != null ? country + (city != null ? ", " + city : "") : "";
        boolean known = browserFamily != null
                && !UserAgentNormalizer.UNKNOWN.equals(browserFamily)
                && !UserAgentNormalizer.OTHER.equals(browserFamily);
        String device = known ? browserFamily + " en " + osFamily : "Dispositivo desconocido";

        users.findByIdAndDeletedAtIsNull(userId).ifPresent(user ->
                notifications.send(EmailType.NEW_DEVICE_LOGIN, userId, user.getEmail(), Map.of(
                        "firstNames", user.getFirstNames(),
                        "fecha", at.toString(),
                        "dispositivo", device,
                        "ubicacion", location)));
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

    private static String truncate(String userAgent) {
        if (userAgent == null || userAgent.length() <= LoginHistory.USER_AGENT_MAX_LENGTH) {
            return userAgent;
        }
        return userAgent.substring(0, LoginHistory.USER_AGENT_MAX_LENGTH);
    }

    /**
     * A user's login history, newest first, with the IP address. For an
     * administrator reading someone else's history; the caller's own page is
     * {@link #getOwnHistory}, which never carries the IP.
     *
     * @param userId the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistory(UUID userId, int page, int size) {
        Page<LoginHistory> result = readPage(userId, page, size);
        List<AccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new AccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getIpAddress(), row.getUserAgent(),
                        row.getCountry(), row.getCity()))
                .toList();
        return new AccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    /**
     * The caller's own login history, newest first. The IP address is not part
     * of the returned type: it is sensitive and the user does not need it.
     *
     * @param userId the caller
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, int page, int size) {
        Page<LoginHistory> result = readPage(userId, page, size);
        List<OwnAccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new OwnAccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getUserAgent(), row.getCountry(), row.getCity()))
                .toList();
        return new OwnAccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    private Page<LoginHistory> readPage(UUID userId, int page, int size) {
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
        return result;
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
