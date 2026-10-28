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
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.HistoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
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
import org.springframework.util.MultiValueMap;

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
    private static final int MAX_PAGE_SIZE = QueryPaging.LEGACY_SIZES.maximumSize();

    /** Wire name of the page index in an error item. */
    private static final String FIELD_PAGE = "page";

    /** Developer-facing text for a page index beyond the last page. */
    private static final String DETAIL_PAGE_OUT_OF_RANGE = "Requested page is out of range.";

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
        Instant at = Instant.now();
        String agent = truncate(client.userAgent());
        LoginHistory row = LoginHistory.create(userId, at, client.ipAddress(), agent,
                place.country(), place.city());

        boolean notify = policy == LoginAlertPolicy.NOTIFY_IF_NEW && properties.alertsEnabled();
        boolean isNew = notify && evaluateIfNew(userId, row, at.minus(properties.retention()));

        history.save(row);

        if (notify && isNew) {
            publishAlert(userId, at, row);
        }
    }

    /**
     * Whether this login is from a device or place the user has not used inside
     * the retention window. A user with no history inside the window gets a
     * silent baseline: no alert. An unrecognized user agent (Other/Unknown) is
     * treated as a new device, never as a known one.
     *
     * @param userId the user who logged in
     * @param row the login about to be recorded, whose derived families and
     *            place are compared
     * @param since logins earlier than this instant do not count as history
     * @return {@code true} when the device or the place is new
     */
    private boolean evaluateIfNew(UUID userId, LoginHistory row, Instant since) {
        if (!history.existsByUserIdAndDeletedAtIsNull(userId, since)) {
            return false; // no login inside the retention window: silent baseline
        }
        String browserFamily = row.getBrowserFamily();
        String osFamily = row.getOsFamily();
        boolean recognized = browserFamily != null
                && !UserAgentNormalizer.UNKNOWN.equals(browserFamily)
                && !UserAgentNormalizer.OTHER.equals(browserFamily);
        boolean isNewDevice = !recognized
                || !history.existsByUserIdAndDevice(userId, browserFamily, osFamily, since);
        boolean isNewPlace = row.getCountry() != null
                && !history.existsByUserIdAndPlace(userId, row.getCountry(), row.getCity(), since);
        return isNewDevice || isNewPlace;
    }

    private void publishAlert(UUID userId, Instant at, LoginHistory row) {
        String country = row.getCountry();
        String city = row.getCity();
        String location = country != null ? country + (city != null ? ", " + city : "") : "";
        String browserFamily = row.getBrowserFamily();
        boolean known = browserFamily != null
                && !UserAgentNormalizer.UNKNOWN.equals(browserFamily)
                && !UserAgentNormalizer.OTHER.equals(browserFamily);
        String device = known ? browserFamily + " en " + row.getOsFamily() : "Dispositivo desconocido";

        users.findByIdAndDeletedAtIsNull(userId).ifPresentOrElse(
                user -> notifications.send(EmailType.NEW_DEVICE_LOGIN, userId, user.getEmail(), Map.of(
                        "firstNames", user.getFirstNames(),
                        "fecha", at.toString(),
                        "dispositivo", device,
                        "ubicacion", location)),
                () -> LOG.warn("LOGIN_ALERT_NOT_SENT userId={} cause=user-not-found", userId));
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
        UUID organizationId = users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::routeNotFound).getOrganizationId();
        return getOwnHistory(userId, organizationId, page, size);
    }

    /** Reads a person's history only in the trusted organization namespace.
     * @param userId authenticated account identifier
     * @param organizationId trusted organization context, or null for platform
     * @param page zero-based page index
     * @param size page size
     * @return the caller's scoped history without IP addresses
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, UUID organizationId, int page, int size) {
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, userId)
                .orElseThrow(ApiException::routeNotFound);
        return ownPage(readPage(userId, page, size));
    }

    /** Reads filtered history only when the account belongs to the trusted namespace.
     * @param userId authenticated account identifier
     * @param organizationId trusted organization context, or null for platform
     * @param parameters reviewed location, UTC date, and paging filters
     * @return filtered own history without IP addresses
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, UUID organizationId,
                                                       MultiValueMap<String, String> parameters) {
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, userId)
                .orElseThrow(ApiException::routeNotFound);
        HistoryQuery query = HistoryQuery.from(parameters, userId);
        Page<LoginHistory> result = history.findAll(query.predicate(), query.page());
        QueryPaging.requireInRange(result);
        return ownPage(result);
    }

    /**
     * Reads own history using filters after resolving the account namespace.
     * @param userId account identifier
     * @param parameters reviewed location, UTC date, and paging filters
     * @return filtered own history without IP addresses
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, MultiValueMap<String, String> parameters) {
        UUID organizationId = users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::routeNotFound).getOrganizationId();
        return getOwnHistory(userId, organizationId, parameters);
    }

    private OwnAccessHistoryPageResponse ownPage(Page<LoginHistory> result) {
        List<OwnAccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new OwnAccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getUserAgent(), row.getCountry(), row.getCity()))
                .toList();
        return new OwnAccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    private Page<LoginHistory> readPage(UUID userId, int page, int size) {
        if (page < 0) {
            throw ApiException.belowMinimum("Page must be zero or greater.", FIELD_PAGE, 0);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.outOfRange("Page size must be between 1 and " + MAX_PAGE_SIZE + ".",
                    "size", 1, MAX_PAGE_SIZE);
        }
        if ((long) page * size > Integer.MAX_VALUE) {
            throw ApiException.outOfRange(DETAIL_PAGE_OUT_OF_RANGE, FIELD_PAGE, 0, Integer.MAX_VALUE / size);
        }
        Page<LoginHistory> result = history.findByUserIdAndDeletedAtIsNull(
                userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "loggedInAt", "id")));
        if (page > 0 && page >= result.getTotalPages()) {
            throw ApiException.outOfRange(DETAIL_PAGE_OUT_OF_RANGE, FIELD_PAGE, 0,
                    Math.max(result.getTotalPages() - 1, 0));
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
        UUID organizationId = users.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(ApiException::routeNotFound).getOrganizationId();
        return getHistoryOf(id, organizationId, page, size);
    }

    /** Reads another account's history only in the trusted organization namespace.
     * @param id target account identifier
     * @param organizationId trusted organization context, or null for platform
     * @param page zero-based page index
     * @param size page size
     * @return the requested page of the target's history
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistoryOf(UUID id, UUID organizationId, int page, int size) {
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, id)
                .orElseThrow(ApiException::routeNotFound);
        return getHistory(id, page, size);
    }
}
