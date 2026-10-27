package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    /** Parameters Backoffice can change; the retention is one of them. */
    private final DynamicParameters dynamicParameters;

    /**
     * @param deviceStore pairs of users and browsers
     * @param tokenStore sessions
     * @param properties retention and limits
     * @param systemClock tells the current instant
     * @param dynamicParametersCache the parameters Backoffice can change
     */
    public DeviceHistoryService(DeviceHistoryStore deviceStore, TokenStore tokenStore,
                                DeviceHistoryProperties properties, @Qualifier("auditClock") Clock systemClock,
                                DynamicParameters dynamicParametersCache) {
        this.store = deviceStore;
        this.sessions = tokenStore;
        this.props = properties;
        this.clock = systemClock;
        this.dynamicParameters = dynamicParametersCache;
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

        List<UUID> others = List.of();
        List<UUID> sharedInClass = List.of();
        boolean usedByCohort = false;
        if (deviceId != null) {
            // Most recent first, so the limit always drops the same, oldest users.
            List<UUID> users = store.usersOf(deviceId, now).entrySet().stream()
                    .filter(entry -> !entry.getKey().equals(request.studentId()))
                    .sorted(Map.Entry.<UUID, Instant>comparingByValue().reversed()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .map(Map.Entry::getKey).toList();
            Set<UUID> inClass = Set.copyOf(request.otherStudentIdsInClass());
            usedByCohort = request.cohortStudentIds() != null
                    && users.stream().anyMatch(Set.copyOf(request.cohortStudentIds())::contains);
            others = users.stream().limit(props.maxIdsPerLookup()).toList();
            // Both computed on the whole list, so the limit never hides someone who confirmed in this
            // class or who belongs to the cohort.
            sharedInClass = users.stream().filter(inClass::contains).limit(props.maxIdsPerLookup()).toList();
        }
        return new DeviceSignalsResponse((int) known, knownForStudent, others, sharedInClass, usedByCohort,
                startedAt);
    }
}
