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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * HU #4068 - the access history of a user: every successful login.
 * IP and location are sensitive, so nothing here logs them.
 */
@Service
public class LoginHistoryService {

    private static final Logger LOG = LoggerFactory.getLogger(LoginHistoryService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final LoginHistoryRepository history;
    private final GeoLocator geo;
    private final UserRepository users;
    private final NotificationEventPublisher notifications;
    private final LoginHistoryProperties properties;

    public LoginHistoryService(LoginHistoryRepository historyRepository,
                               GeoLocator geoLocator,
                               UserRepository userRepository,
                               NotificationEventPublisher notificationEventPublisher,
                               LoginHistoryProperties historyProperties) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.users = userRepository;
        this.notifications = notificationEventPublisher;
        this.properties = historyProperties;
    }

    /**
     * Records a login inside the current login transaction.
     * If the login is from a new device, it queues a notification via outbox.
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
        history.save(row);

        if (policy == LoginAlertPolicy.NOTIFY_IF_NEW && isNew && properties.alertsEnabled()) {
            publishAlert(userId, now, browserFamily, osFamily, country, city);
        }
    }

    /**
     * Evaluates if this login is from a new device or location compared to the user's
     * retention window (default 30 days). If no previous logins exist, it is a silent baseline.
     */
    private boolean evaluateIfNew(UUID userId, String agent, String browserFamily,
                                  String osFamily, String country, String city) {
        if (!history.existsByUserIdAndDeletedAtIsNull(userId)) {
            return false; // first login ever, silent baseline
        }

        boolean isNewDevice = browserFamily != null && !history.existsByUserIdAndDevice(userId, browserFamily, osFamily);
        return isNewDevice || (country != null && !history.existsByUserIdAndPlace(userId, country, city));
    }

    private void publishAlert(UUID userId, Instant now, String browserFamily, String osFamily,
                              String country, String city) {
        String location = country != null ? country + (city != null ? ", " + city : "") : "";
        boolean isKnown = browserFamily != null
                && !browserFamily.equals(UserAgentNormalizer.UNKNOWN)
                && !browserFamily.equals(UserAgentNormalizer.OTHER);
        String device = isKnown ? browserFamily + " en " + osFamily : "Dispositivo desconocido";

        users.findByIdAndDeletedAtIsNull(userId).ifPresent(user -> {
            notifications.send(EmailType.NEW_DEVICE_LOGIN, userId, user.getEmail(), Map.of(
                    "firstNames", user.getFirstNames(),
                    "fecha", now.toString(),
                    "dispositivo", device,
                    "ubicacion", location
            ));
        });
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
     * Admin view of a user's access history, paginated and sorted newest-first.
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
     * Finds another user's login history (for ADMIN access).
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistoryOf(UUID id, int page, int size) {
        users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        return getHistory(id, page, size);
    }

    /**
     * Self-service access history for the authenticated user, excluding IP and exact user agent.
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, int page, int size) {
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
        List<OwnAccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new OwnAccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getUserAgent(),
                        row.getCountry(), row.getCity()))
                .toList();
        return new OwnAccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }
}
