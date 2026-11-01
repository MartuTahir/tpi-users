package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLogoUrls;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Requests outgoing mail by writing mail-request events to the outbox. This
 * service does not render e-mails: the notifications service owns the
 * templates and renders the HTML from the {@code variables} handed off here.
 * The events travel in the snake_case wire tpi-notifications reads (its
 * application configures Jackson {@code SNAKE_CASE}), never camelCase.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class NotificationEventPublisher {

    /** Pattern guarding display names loaded from persisted organization rows. */
    private static final Pattern DISPLAY_NAME_PATTERN = Pattern.compile(OrganizationBranding.DISPLAY_NAME_PATTERN);
    /** Pattern allowing only the validated HTTPS logo URLs used by organization branding. */
    private static final Pattern LOGO_URL_PATTERN = Pattern.compile(OrganizationBranding.LOGO_URL_PATTERN);
    /** Pattern allowing only the validated hex colors used by organization branding. */
    private static final Pattern PRIMARY_COLOR_PATTERN = Pattern.compile(OrganizationBranding.COLOR_PATTERN);

    /** Writes mail-request events to the transactional outbox. */
    private final AccountEventPublisher outbox;
    /** Kafka topic names used when publishing mail-request events. */
    private final KafkaTopicsProperties topics;
    /** Snake_case serializer of the {@code notifications.events} contract. */
    private final NotificationEventWire wire;
    /** Organization identity and brand values used by organization-scoped mail. */
    private final OrganizationRepository organizations;
    /** Resolves the absolute logo address mail clients can load. */
    private final OrganizationLogoUrls logoUrls;

    /**
     * A mail request handed off to the notifications service. Field names
     * mirror the {@code MailRequestedPayload} contract it deserializes into.
     * A null correlation id is omitted, so mails that predate it keep their
     * original shape.
     *
     * @param to recipient address
     * @param variables template variables the notifications service fills in
     * @param correlationId identifier delivery results come back with, or null
     * @param organization optional organization branding for the recipient
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MailRequestedPayload(String to, Map<String, Object> variables, String correlationId,
                                       MailOrganizationBranding organization) {
        /**
         * Rejects a payload with a missing recipient or variables map.
         *
         * @param to recipient address
         * @param variables template variables
         * @param correlationId identifier delivery results come back with
         * @param organization optional organization branding for the recipient
         */
        public MailRequestedPayload {
            Objects.requireNonNull(to, "to is required");
            Objects.requireNonNull(variables, "variables is required");
        }
    }

    /** Public brand data attached to organization-scoped mail requests.
     * @param displayName validated public name, falling back to the organization name
     * @param logoUrl optional validated HTTPS logo URL
     * @param primaryColor optional validated hexadecimal brand color
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MailOrganizationBranding(String displayName, String logoUrl, String primaryColor) {

        private static MailOrganizationBranding from(Organization organization, String logoUrl) {
            String displayName = organization.getDisplayName();
            if (displayName == null || displayName.length() > OrganizationBranding.MAX_DISPLAY_NAME_LENGTH
                    || !DISPLAY_NAME_PATTERN.matcher(displayName).matches()) {
                throw new IllegalStateException("Organization display name is invalid for mail branding");
            }
            return new MailOrganizationBranding(displayName, validLogo(logoUrl),
                    validColor(organization.getPrimaryColor()));
        }

        private static String validLogo(String logoUrl) {
            return logoUrl != null && logoUrl.length() <= OrganizationBranding.MAX_LOGO_URL_LENGTH
                    && LOGO_URL_PATTERN.matcher(logoUrl).matches() ? logoUrl : null;
        }

        private static String validColor(String primaryColor) {
            return primaryColor != null && primaryColor.length() <= OrganizationBranding.MAX_COLOR_LENGTH
                    && PRIMARY_COLOR_PATTERN.matcher(primaryColor).matches() ? primaryColor : null;
        }
    }

    /**
     * @param accountEventPublisher writes mail-request events to the outbox
     * @param kafkaTopicsProperties Kafka topic names for mail-request events
     * @param notificationEventWire serializer of the notifications.events wire
     * @param organizationRepository reads recipient organizations and their public branding
     * @param organizationLogoUrls builds the absolute logo address of an uploaded logo
     */
    public NotificationEventPublisher(
            AccountEventPublisher accountEventPublisher,
            KafkaTopicsProperties kafkaTopicsProperties,
            NotificationEventWire notificationEventWire,
            OrganizationRepository organizationRepository,
            OrganizationLogoUrls organizationLogoUrls) {
        this.outbox = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
        this.wire = notificationEventWire;
        this.organizations = organizationRepository;
        this.logoUrls = organizationLogoUrls;
    }

    /**
     * Writes a mail-request event for {@code type} to the outbox for {@code userId}.
     *
     * @param type email type to request
     * @param userId user the notification belongs to
     * @param to recipient address
     * @param variables template variables
     * @return the {@code event_id} of the mail request, the id its delivery result quotes back
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID send(EmailType type, UUID userId, String to, Map<String, Object> variables) {
        UUID organizationId = outbox.userOrganization(userId);
        return send(type, "user", userId, organizationId, to, variables);
    }

    /**
     * Writes a mail request associated with an aggregate that is not a user.
     * This is used when an e-mail must be sent before the recipient has an
     * account, such as a whitelist registration invitation.
     *
     * @param type email type to request
     * @param aggregateType aggregate category associated with the request
     * @param aggregateId aggregate identifier and Kafka partitioning key
     * @param organizationId organization read from the aggregate's source row
     * @param to recipient address
     * @param variables template variables
     * @return the {@code event_id} of the mail request, the id its delivery result quotes back
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID send(EmailType type, String aggregateType, UUID aggregateId, UUID organizationId,
                     String to, Map<String, Object> variables) {
        return send(type, aggregateType, aggregateId, organizationId, null, to, variables);
    }

    /**
     * Writes a mail request correlated with an aggregate, for flows whose
     * delivery results come back identified by that correlation id (E4:
     * course invitations, {@code correlationId} = {@code rosterEntryId}).
     *
     * @param type email type to request
     * @param aggregateType aggregate category associated with the request
     * @param aggregateId aggregate identifier and Kafka partitioning key
     * @param organizationId organization read from the aggregate's source row
     * @param correlationId identifier the delivery result will quote back
     * @param to recipient address
     * @param variables template variables
     * @return the {@code event_id} of the mail request, the id its delivery result quotes back
     */
    @SuppressWarnings("PMD.CommentSize") // 2 @param entries push past the 6-line cap
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID send(EmailType type, String aggregateType, UUID aggregateId, UUID organizationId,
                     String correlationId,
                     String to, Map<String, Object> variables) {
        EventEnvelope<MailRequestedPayload> envelope = EventEnvelope.create(type.eventType(), 1,
                organizationId, new MailRequestedPayload(to, variables, correlationId,
                        organizationBranding(organizationId)));
        outbox.publishSerialized(
                topics.notificationsEvents(),
                aggregateId.toString(),
                envelope,
                aggregateType,
                aggregateId,
                wire.serialize(envelope));
        return envelope.eventId();
    }

    private MailOrganizationBranding organizationBranding(UUID organizationId) {
        if (organizationId == null) {
            return null;
        }
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organization not found for mail request"));
        return hasOwnBranding(organization)
                ? MailOrganizationBranding.from(organization, logoUrls.mailUrl(organization)) : null;
    }

    /** An organization with no stored display name, logo or color sends mail with the platform brand.
     * @param organization organization whose branding is checked
     * @return true when the organization stores at least one branding value
     */
    private static boolean hasOwnBranding(Organization organization) {
        String storedName = organization.getStoredDisplayName();
        return (storedName != null && !storedName.isBlank())
                || organization.getLogoUrl() != null
                || organization.getLogoRef() != null
                || organization.getPrimaryColor() != null;
    }
}
