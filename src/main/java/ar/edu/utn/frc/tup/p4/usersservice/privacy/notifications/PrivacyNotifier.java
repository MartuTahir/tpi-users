package ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.privacy.wire.RequestReceivedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

/**
 * Tells the person about each step of their request: a
 * {@code DATA_RIGHTS_REQUEST_*} event for tpi-notifications and, until it
 * consumes {@code privacy.events}, a mail through the existing channel.
 * Rejections and expiry carry the norm and the text about the AAIP and
 * habeas data; the legal deadline is never suspended by an information request.
 */
@Service
public class PrivacyNotifier {

    /** Mail kind of each event, read by the template. */
    private static final Map<String, String> KINDS = Map.of(
            PrivacyEventTypes.REQUEST_RECEIVED, "RECEIVED",
            PrivacyEventTypes.REQUEST_IDENTITY_VERIFIED, "IDENTITY_VERIFIED",
            PrivacyEventTypes.REQUEST_INFO_REQUESTED, "INFO_REQUESTED",
            PrivacyEventTypes.REQUEST_APPROVED, "APPROVED",
            PrivacyEventTypes.REQUEST_REJECTED, "REJECTED",
            PrivacyEventTypes.REQUEST_CANCELLED, "CANCELLED",
            PrivacyEventTypes.REQUEST_EXPIRED, "EXPIRED",
            PrivacyEventTypes.REQUEST_DEADLINE_WARNING, "DEADLINE_WARNING",
            PrivacyEventTypes.REQUEST_COMPLETED, "COMPLETED");

    /** Mail channel used when the person chose the official channel. */
    private static final String OFFICIAL_CHANNEL = "OFFICIAL_CHANNEL";

    /** Event publisher. */
    private final PrivacyEventPublisher events;

    /** Mail requests. */
    private final NotificationEventPublisher mails;

    /** Accounts. */
    private final UserRepository users;

    /**
     * @param publisher  event publisher
     * @param mailSender mail requests
     * @param userRepository accounts
     */
    public PrivacyNotifier(PrivacyEventPublisher publisher, NotificationEventPublisher mailSender,
                           UserRepository userRepository) {
        this.events = publisher;
        this.mails = mailSender;
        this.users = userRepository;
    }

    /**
     * @param request   the request
     * @param eventType one of the DATA_RIGHTS_REQUEST_* events
     * @param extra     extra codes: norm, status... (no names, no e-mail)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyPerson(DataRequest request, String eventType, Map<String, Object> extra) {
        if (PrivacyEventTypes.REQUEST_RECEIVED.equals(eventType)) {
            events.publish(eventType, request.userId(), request.organizationId(),
                    new RequestReceivedPayload(request.id().toString(), request.number(),
                            request.userId().toString(), request.type().name(),
                            request.requesterType().name(), request.responseChannel(),
                            request.locale(), request.dueAt().toString(), request.scopeKey()));
        } else {
            Map<String, Object> payload = new HashMap<>(extra);
            payload.put("request_id", request.id().toString());
            payload.put("request_number", request.number());
            payload.put("user_id", request.userId().toString());
            payload.put("type", request.type().name());
            payload.put("status", request.status().name());
            payload.put("locale", request.locale());
            payload.put("institution_id", request.scopeKey());
            events.publish(eventType, request.userId(), request.organizationId(), payload);
        }
        if (!OFFICIAL_CHANNEL.equals(request.responseChannel())) {
            users.findById(request.userId()).ifPresent(user -> mails.send(
                    EmailType.PRIVACY_REQUEST_UPDATE, user.getId(), user.getEmail(),
                    mailVariables(request, eventType, extra, user.getFirstNames())));
        }
    }

    private static Map<String, Object> mailVariables(DataRequest request, String eventType,
                                                     Map<String, Object> extra, String firstNames) {
        Map<String, Object> variables = new HashMap<>(extra);
        variables.put("firstNames", firstNames);
        variables.put("kind", KINDS.getOrDefault(eventType, "UPDATE"));
        variables.put("number", request.number());
        variables.put("type", request.type().name());
        variables.put("status", request.status().name());
        variables.put("locale", request.locale());
        variables.put("dueAt", request.dueAt().toString());
        return variables;
    }
}
