package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ActiveSessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;

/** Lists and remotely closes a person's active sessions. */
@Service
public class SessionManagementService {

    /** Active sessions and refresh-family revocation markers. */
    private final TokenStore store;
    /** Transactional audit-event publisher. */
    private final AccountEventPublisher events;
    /** Destination topic catalogue. */
    private final KafkaTopicsProperties topics;
    /** Publishes security notifications. */
    private final NotificationEventPublisher mails;
    /** User credentials and contact data. */
    private final CredentialService credentials;

    /**
     * Creates the service with its persistence and audit collaborators.
     * @param tokenStore active-session persistence
     * @param eventPublisher audit-event publisher
     * @param kafkaTopics destination topic catalogue
     * @param notificationPublisher publishes security notifications
     * @param credentialService reads user contact info
     */
    public SessionManagementService(TokenStore tokenStore, AccountEventPublisher eventPublisher,
                                    KafkaTopicsProperties kafkaTopics,
                                    NotificationEventPublisher notificationPublisher,
                                    CredentialService credentialService) {
        this.store = tokenStore;
        this.events = eventPublisher;
        this.topics = kafkaTopics;
        this.mails = notificationPublisher;
        this.credentials = credentialService;
    }

    /**
     * Returns all active sessions, marking the one making this request.
     * @param userId session owner
     * @param currentSid current session identifier
     * @return active sessions visible to their owner
     */
    public List<ActiveSessionResponse> list(UUID userId, String currentSid) {
        return store.findSessions(userId).stream()
                .map(session -> response(session, currentSid))
                .toList();
    }

    /**
     * Closes a single non-current session. Missing sessions are already closed.
     * @param userId session owner
     * @param currentSid current session identifier
     * @param targetSid session identifier to close
     */
    @Transactional
    public void close(UUID userId, String currentSid, String targetSid) {
        if (targetSid.equals(currentSid)) {
            throw ApiException.cannotCloseCurrentSession("The current session cannot be closed remotely.");
        }
        store.findSession(userId, targetSid).ifPresent(session -> {
            revoke(session);
            store.deleteSession(userId, targetSid);
            audit(userId, currentSid, List.of(targetSid));
            sendSecurityEmail(userId);
        });
    }

    /**
     * Closes every session owned by the user except the current one.
     * @param userId session owner
     * @param currentSid current session identifier
     */
    @Transactional
    public void closeOthers(UUID userId, String currentSid) {
        List<TokenStore.SessionData> targets = store.findSessions(userId).stream()
                .filter(session -> !session.sid().equals(currentSid))
                .toList();
        targets.forEach(session -> {
            revoke(session);
            store.deleteSession(userId, session.sid());
        });
        if (!targets.isEmpty()) {
            audit(userId, currentSid, targets.stream().map(TokenStore.SessionData::sid).toList());
            sendSecurityEmail(userId);
        }
    }

    private void revoke(TokenStore.SessionData session) {
        if (session.familyId() != null) {
            store.revokeFamily(session.familyId());
        }
    }

    private void sendSecurityEmail(UUID userId) {
        var backup = credentials.backupMailbox(userId);
        if (backup.accountEmail() != null) {
            mails.send(ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType.SECURITY_SESSION_CLOSED,
                    userId, backup.accountEmail(), java.util.Map.of(
                            "firstNames", backup.firstNames() == null ? "" : backup.firstNames()
                    ));
        }
    }

    private void audit(UUID userId, String currentSid, List<String> closedSids) {
        events.publish(topics.identityAuditEvents(), userId.toString(), "SESSIONS_REMOTELY_CLOSED", 1,
                "session", userId,
                new SessionsClosedPayload(userId.toString(), currentSid, closedSids));
    }

    private ActiveSessionResponse response(TokenStore.SessionData session, String currentSid) {
        return new ActiveSessionResponse(session.sid(), device(session.userAgent()), browser(session.userAgent()),
                session.ipAddress(), session.country(), session.city(), session.startedAt(),
                session.lastUsedAt(), session.sid().equals(currentSid));
    }

    private String browser(String userAgent) {
        String ua = normalized(userAgent);
        if (ua.contains("edg/")) {
            return "Edge";
        }
        if (ua.contains("firefox/")) {
            return "Firefox";
        }
        if (ua.contains("chrome/") || ua.contains("crios/")) {
            return "Chrome";
        }
        if (ua.contains("safari/")) {
            return "Safari";
        }
        return "Unknown";
    }

    private String device(String userAgent) {
        String ua = normalized(userAgent);
        if (ua.contains("android")) {
            return "Android";
        }
        if (ua.contains("iphone") || ua.contains("ipad")) {
            return "iOS";
        }
        if (ua.contains("windows")) {
            return "Windows";
        }
        if (ua.contains("mac os") || ua.contains("macintosh")) {
            return "macOS";
        }
        if (ua.contains("linux")) {
            return "Linux";
        }
        return "Unknown";
    }

    private String normalized(String userAgent) {
        return userAgent == null ? "" : userAgent.toLowerCase(Locale.ROOT);
    }

    private record SessionsClosedPayload(String userId, String currentSessionId,
                                         List<String> closedSessionIds) {
    }
}
