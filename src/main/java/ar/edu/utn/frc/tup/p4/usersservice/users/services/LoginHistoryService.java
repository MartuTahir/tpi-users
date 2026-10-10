package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.LoginAlertPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * HU #4068 - the access history of a user: every successful login.
 * IP and location are sensitive, so nothing here logs them.
 */
@SuppressWarnings("PMD.CommentSize")
@Service
public class LoginHistoryService {

    private static final Logger LOG = LoggerFactory.getLogger(LoginHistoryService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final LoginHistoryRepository history;
    private final GeoLocator geo;
    private final UserRepository users;
    private final NotificationEventPublisher notifications;
    private final TransactionTemplate nestedTx;
    private final LoginHistoryProperties properties;
    
    @Value("${users.login-alerts.enabled:false}")
    private boolean loginAlertsEnabled;

    public LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                               UserRepository userRepository, NotificationEventPublisher notificationEventPublisher,
                               PlatformTransactionManager transactionManager,
                               LoginHistoryProperties historyProperties) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.users = userRepository;
        this.notifications = notificationEventPublisher;
        this.properties = historyProperties;
        
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.nestedTx = template;
    }

    /**
     * Records a login inside the current login transaction.
     * If the login is from a new device, it sends a notification (if enabled) inside a savepoint.
     *
     * @param userId the user who logged in
     * @param client where the request came from
     * @param policy whether to notify on new device/location or just record history
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLoginHistory(UUID userId, ClientContext client, LoginAlertPolicy policy) {
        if (client == null || client.ipAddress() == null) {
            return;
        }

        GeoLocation place = locateSafely(client.ipAddress());
        String country = place.country();
        String city = place.city();
        String agent = truncate(client.userAgent());
        String browserFamily = UserAgentNormalizer.getBrowserFamily(agent);
        String osFamily = UserAgentNormalizer.getOsFamily(agent);
        Instant now = Instant.now();

        boolean isNew = evaluateIfNew(userId, agent, browserFamily, osFamily, country, city);

        LoginHistory row = LoginHistory.create(
                userId, now, client.ipAddress(), agent, country, city);
        try { history.save(row); } catch (Exception e) { LOG.error("Failed to save login history", e); return; }

        if (policy == LoginAlertPolicy.NOTIFY_IF_NEW && isNew && loginAlertsEnabled) {
            publishSafely(userId, now, browserFamily, osFamily, country, city);
        }
    }

    private boolean evaluateIfNew(UUID userId, String agent, String browserFamily,
                                  String osFamily, String country, String city) {
        if (!history.existsByUserIdAndDeletedAtIsNull(userId)) {
            return false; // first login ever, silent baseline
        }
        
        // D2: legacy baseline
        if (history.existsByUserIdAndDeletedAtIsNullAndBrowserFamilyIsNull(userId)) {
            // legacy rows exist, don't alert for device, but do alert for location
            boolean isNewLocation = country != null && !history.existsByUserIdAndPlace(userId, country, city);
            return isNewLocation;
        }

        boolean isNewDevice = agent != null && !history.existsByUserIdAndDevice(userId, browserFamily, osFamily, agent);
        boolean isNewLocation = country != null && !history.existsByUserIdAndPlace(userId, country, city);
        return isNewDevice || isNewLocation;
    }

    private void publishSafely(UUID userId, Instant now, String browserFamily, String osFamily, String country, String city) {
        try {
            nestedTx.executeWithoutResult(status -> {
                String location = country != null ? country + (city != null ? ", " + city : "") : "";
                String device = browserFamily != null ? browserFamily + " en " + osFamily : "Dispositivo desconocido";
                
                users.findByIdAndDeletedAtIsNull(userId).ifPresent(user -> {
                    notifications.send(EmailType.NEW_DEVICE_LOGIN, userId, user.getEmail(), Map.of(
                            "firstNames", user.getFirstNames(),
                            "fecha", now.toString(),
                            "dispositivo", device,
                            "ubicacion", location
                    ));
                });
            });
        } catch (RuntimeException failure) {
            LOG.warn("NEW_DEVICE_ALERT_NOT_PUBLISHED userId={} cause={}", userId, failure.getClass().getSimpleName());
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

    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistoryOf(UUID id, int page, int size) {
        users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        return getHistory(id, page, size);
    }
}
