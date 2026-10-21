package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceData;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * DEC-56: credential-free audit evidence of the trusted devices, written to the outbox in the
 * caller's transaction. Nobody is told by mail or notification (product decision): these
 * events are the only trace, and any later alert can consume them without redesign.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public class TrustedDeviceAudit {

    /** Why a trusted device stopped being one. */
    public enum RemovalReason {
        /** Its owner revoked it, one or all. */
        USER,
        /** Pushed out by a newer device when the limit was reached. */
        EVICTED,
        /** Dropped because the administrator lowered the limit. */
        LIMIT_REDUCED,
        /** Revoked by the system: a theft signal or an account change. */
        SECURITY
    }

    /** Aggregate type the events are filed under. */
    private static final String AGGREGATE = "user";

    /** Transactional outbox publisher. */
    private final AccountEventPublisher events;

    /** Destination topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * @param eventPublisher transactional outbox publisher
     * @param kafkaTopics destination topic catalogue
     */
    public TrustedDeviceAudit(AccountEventPublisher eventPublisher, KafkaTopicsProperties kafkaTopics) {
        this.events = eventPublisher;
        this.topics = kafkaTopics;
    }

    /**
     * @param userId the owner
     * @param device the device that was trusted
     */
    public void added(UUID userId, TrustedDeviceData device) {
        publish(userId, "TRUSTED_DEVICE_ADDED", new Added(userId.toString(), device.id(), device.device(),
                device.browser(), device.ipAddress(), device.country(), device.city(),
                Instant.ofEpochMilli(device.createdAt())));
    }

    /**
     * @param userId the owner
     * @param deviceId the device that stopped being trusted
     * @param reason why
     */
    public void removed(UUID userId, String deviceId, RemovalReason reason) {
        publish(userId, "TRUSTED_DEVICE_REMOVED", new Removed(userId.toString(), deviceId, reason.name()));
    }

    /**
     * @param userId the owner
     * @param deviceId the device whose old token was replayed
     * @param revoked how many devices were revoked in response
     */
    public void theftDetected(UUID userId, String deviceId, int revoked) {
        publish(userId, "TRUSTED_DEVICE_THEFT_DETECTED", new Theft(userId.toString(), deviceId, revoked));
    }

    private void publish(UUID userId, String type, Object payload) {
        events.publish(topics.identityAuditEvents(), userId.toString(), type, 1, AGGREGATE, userId, payload);
    }

    private record Added(String userId, String deviceId, String device, String browser, String ipAddress,
                         String country, String city, Instant createdAt) {
    }

    private record Removed(String userId, String deviceId, String reason) {
    }

    private record Theft(String userId, String deviceId, int revokedDevices) {
    }
}
