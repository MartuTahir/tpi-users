package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher.EventSource;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OrganizationEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationBrandingAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationEmailDomainAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationManagementAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationBrandingAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationEmailDomainAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationManagementAuditRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** Writes the platform organization audit and its provisioning event in the caller's transaction. */
@Component
@SuppressWarnings("PMD.CommentSize")
public class OrganizationAuditRecorder {

    /** Append-only organization audit. */
    private final OrganizationManagementAuditRepository audit;
    /** Append-only detail audit for email-domain changes. */
    private final OrganizationEmailDomainAuditRepository domainAudit;
    /** Transactional outbox writer. */
    private final AccountEventPublisher events;
    /** Kafka destination names. */
    private final KafkaTopicsProperties topics;
    /** Append-only detail audit for branding changes. */
    private final OrganizationBrandingAuditRepository brandingAudit;
    /** Operation time source. */
    private final Clock clock;

    /** Creates the recorder.
     *
     * @param auditRepository append-only organization audit
     * @param domainAuditRepository append-only email-domain audit
     * @param brandingAuditRepository append-only branding audit
     * @param eventPublisher transactional outbox writer
     * @param topicProperties Kafka destinations
     * @param timeSource operation clock
     */
    public OrganizationAuditRecorder(OrganizationManagementAuditRepository auditRepository,
                                     OrganizationEmailDomainAuditRepository domainAuditRepository,
                                     OrganizationBrandingAuditRepository brandingAuditRepository,
                                     AccountEventPublisher eventPublisher,
                                     KafkaTopicsProperties topicProperties,
                                     Clock timeSource) {
        this.audit = auditRepository;
        this.domainAudit = domainAuditRepository;
        this.brandingAudit = brandingAuditRepository;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.clock = timeSource;
    }

    /** Records a complete before/after email-domain change in the caller's transaction.
     * @param organizationId organization changed
     * @param actorUserId operator account that made the change
     * @param previousDomains prior allow-list
     * @param nextDomains replacement allow-list
     */
    public void recordEmailDomains(UUID organizationId, UUID actorUserId,
                                   List<String> previousDomains, List<String> nextDomains) {
        String traceparent = MDCTraceContext.traceparent();
        String traceId = traceparent == null ? null : traceparent.split("-", -1)[1];
        domainAudit.save(OrganizationEmailDomainAuditEntry.of(organizationId, actorUserId, previousDomains,
                nextDomains, traceId, MDCTraceContext.requestId(), clock.instant()));
    }

    /** Records a complete before/after branding change in the caller's transaction.
     * @param organizationId organization changed
     * @param actorUserId platform account that made the change
     * @param previous branding before the update
     * @param next branding after the update
     */
    public void recordBranding(UUID organizationId, UUID actorUserId, OrganizationBranding previous,
                               OrganizationBranding next) {
        String traceparent = MDCTraceContext.traceparent();
        String traceId = traceparent == null ? null : traceparent.split("-", -1)[1];
        brandingAudit.save(OrganizationBrandingAuditEntry.of(organizationId, actorUserId, previous, next,
                traceId, MDCTraceContext.requestId(), clock.instant()));
    }

    /** Records a platform operation with request correlation context.
     *
     * @param organizationId organization changed
     * @param actorUserId platform account that made the change
     * @param action operation name
     * @param targetEmail invited address, or null
     */
    public void record(UUID organizationId, UUID actorUserId, OrganizationManagementAuditEntry.Action action,
                       String targetEmail) {
        String traceparent = MDCTraceContext.traceparent();
        String traceId = traceparent == null ? null : traceparent.split("-", -1)[1];
        audit.save(OrganizationManagementAuditEntry.of(organizationId, actorUserId, action,
                targetEmail, traceId, MDCTraceContext.requestId(), clock.instant()));
    }

    /** Publishes the first completed organization provisioning through the outbox.
     * @param organization provisioned row
     */
    public void publishCreated(Organization organization) {
        events.publish(topics.usersEvents(), organization.getId().toString(),
                OrganizationEventType.ORGANIZATION_CREATED.name(), 1,
                new EventSource("organization", organization.getId(), organization.getId()),
                new OrganizationCreatedPayload(organization.getId().toString(), organization.getSlug(),
                        organization.getStatus().name(), organization.getAllowedEmailDomains()));
    }

    /** Publishes an organization lifecycle state through the outbox.
     * @param organizationId changed organization
     * @param status committed status value
     * @param eventType lifecycle event type
     */
    public void publishStatus(UUID organizationId, Organization.Status status,
                              OrganizationEventType eventType) {
        events.publish(topics.usersEvents(), organizationId.toString(), eventType.name(), 1,
                new EventSource("organization", organizationId, organizationId),
                new OrganizationStatusPayload(organizationId.toString(), status.name()));
    }

    /** Fields of the organization creation event.
     * @param organizationId organization identifier
     * @param slug immutable organization slug
     * @param status initial state
     * @param allowedEmailDomains accepted signup domains, empty for unrestricted signups
     */
    public record OrganizationCreatedPayload(String organizationId, String slug, String status,
                                             List<String> allowedEmailDomains) { }

    /** Fields of an organization status event.
     * @param organizationId organization identifier
     * @param status current lifecycle state
     */
    public record OrganizationStatusPayload(String organizationId, String status) { }
}
