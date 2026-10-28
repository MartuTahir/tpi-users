package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.OrganizationResourcePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Remembers which browsers a user logs in from and answers the attendance service about them.
 * The signals only warn a professor; nothing here decides whether attendance is accepted.
 */
@SuppressWarnings("PMD.CommentSize")
@Service
public class DeviceHistoryService {

    /** Logger. Never receives a device id. */
    private static final Logger LOG = LoggerFactory.getLogger(DeviceHistoryService.class);

    /** Pairs of users and browsers. */
    private final DeviceHistoryStore store;

    /** Sessions, to know when the current one began. */
    private final TokenStore sessions;

    /** Retention and limits. */
    private final DeviceHistoryProperties props;

    /** Tells the current instant. */
    private final Clock clock;

    /** User ownership used to keep third-party device history inside the request organization. */
    private final OrganizationResourcePolicy organizationPolicy;

    /** Parameters Backoffice can change; the retention is one of them. */
    private final DynamicParameters dynamicParameters;

    /**
     * @param deviceStore pairs of users and browsers
     * @param tokenStore sessions
     * @param properties retention and limits
     * @param systemClock tells the current instant
     * @param resourcePolicy persisted user ownership through the shared boundary
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    @Autowired
    public DeviceHistoryService(DeviceHistoryStore deviceStore, TokenStore tokenStore,
                                DeviceHistoryProperties properties, @Qualifier("auditClock") Clock systemClock,
                                OrganizationResourcePolicy resourcePolicy,
                                DynamicParameters dynamicParametersCache) {
        this.store = deviceStore;
        this.sessions = tokenStore;
        this.props = properties;
        this.clock = systemClock;
        this.organizationPolicy = resourcePolicy;
        this.dynamicParameters = dynamicParametersCache;
    }

    /**
     * Compatibility constructor for isolated device-history tests.
     * @param deviceStore pairs of users and browsers
     * @param tokenStore sessions
     * @param properties retention and limits
     * @param systemClock tells the current instant
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public DeviceHistoryService(DeviceHistoryStore deviceStore, TokenStore tokenStore,
                                DeviceHistoryProperties properties, Clock systemClock,
                                DynamicParameters dynamicParametersCache) {
        this(deviceStore, tokenStore, properties, systemClock, null, dynamicParametersCache);
    }

    /**
     * Records a login. It never fails the login: the history is a signal, not a requirement.
     *
     * @param userId the user who logged in
     * @param deviceId the browser's device id, or {@code null} when there is none
     */
    public void recordLogin(UUID userId, String deviceId) {
        if (deviceId == null) {
            return;
        }
        try {
            store.record(userId, deviceId, clock.instant(), dynamicParameters.deviceHistoryRetention());
        } catch (RuntimeException ex) {
            LOG.warn("The device history could not be written for user {}", userId, ex);
        }
    }

    /**
     * Answers what is known about the device a student confirms from.
     *
     * @param request the student, the device, the session and the students already in the class
     * @return the signals the attendance rules need
     */
    public DeviceSignalsResponse signals(DeviceSignalsRequest request) {
        return signals(request, null);
    }

    /** Answers device signals after scoping all third-party identities to one organization.
     * @param request device and class context
     * @param organizationId trusted organization scope
     * @return the signals visible in the supplied organization
     */
    public DeviceSignalsResponse signals(DeviceSignalsRequest request, UUID organizationId) {
        Instant now = clock.instant();
        Instant startedAt = sessions.findSession(request.studentId(), request.sessionId())
                .map(TokenStore.SessionData::startedAt).orElse(null);
        // Without a start we cannot tell which pairs this login created, so all of them
        // count as known: fewer alerts, never a false one.
        long cutoff = startedAt == null ? Long.MAX_VALUE : startedAt.toEpochMilli();

        Map<String, Instant> devices = store.devicesOf(request.studentId(), now);
        long known = devices.values().stream().filter(seen -> seen.toEpochMilli() < cutoff).count();
        String deviceId = request.deviceId();
        boolean knownForStudent = deviceId != null && devices.containsKey(deviceId)
                && devices.get(deviceId).toEpochMilli() < cutoff;

        DeviceUse deviceUse = deviceId == null ? DeviceUse.empty() : deviceUse(request, organizationId, deviceId, now);
        return new DeviceSignalsResponse((int) known, knownForStudent, deviceUse.otherUserIds(),
                deviceUse.sharedInClass(), deviceUse.usedByCohort(), startedAt);
    }

    private DeviceUse deviceUse(DeviceSignalsRequest request, UUID organizationId, String deviceId, Instant now) {
        Map<UUID, Instant> deviceUsers = store.usersOf(deviceId, now);
        // Most recent first, so the limit always drops the same, oldest users.
        List<UUID> otherUserIds = deviceUsers.entrySet().stream()
                .filter(entry -> !entry.getKey().equals(request.studentId()))
                .sorted(Map.Entry.<UUID, Instant>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).toList();
        otherUserIds = scopeToOrganization(organizationId, otherUserIds);
        Set<UUID> inClass = Set.copyOf(scopeToOrganization(organizationId, request.otherStudentIdsInClass()));
        List<UUID> scopedCohort = request.cohortStudentIds() == null ? null
                : scopeToOrganization(organizationId, request.cohortStudentIds());
        boolean usedByCohort = scopedCohort != null
                && otherUserIds.stream().anyMatch(Set.copyOf(scopedCohort)::contains);
        // Both derived values use the whole list, so the output limit cannot hide a class or cohort match.
        List<UUID> limitedOthers = otherUserIds.stream().limit(props.maxIdsPerLookup()).toList();
        List<UUID> sharedInClass = otherUserIds.stream().filter(inClass::contains)
                .limit(props.maxIdsPerLookup()).toList();
        return new DeviceUse(limitedOthers, sharedInClass, usedByCohort);
    }

    private List<UUID> scopeToOrganization(UUID organizationId, java.util.Collection<UUID> candidateIds) {
        if (organizationPolicy == null) {
            return List.copyOf(candidateIds);
        }
        return organizationPolicy.existingUserIds(organizationId, candidateIds);
    }

    private record DeviceUse(List<UUID> otherUserIds, List<UUID> sharedInClass, boolean usedByCohort) {
        private static DeviceUse empty() {
            return new DeviceUse(List.of(), List.of(), false);
        }
    }
}
