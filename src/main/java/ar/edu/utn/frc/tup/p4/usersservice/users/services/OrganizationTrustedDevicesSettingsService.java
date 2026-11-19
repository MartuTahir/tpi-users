package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationTrustedDevicesSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TrustedDevicesSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationTrustedDevicesAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationTrustedDevicesAuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/** Reads and changes the maximum of trusted devices of an organization. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class OrganizationTrustedDevicesSettingsService {

    /** Snapshot of what the actor may do in its organization. */
    private final EffectivePermissionService permissions;

    /** Organization rows that carry the value. */
    private final OrganizationRepository organizations;

    /** The platform limit, for an organization without a value of its own. */
    private final TrustedDeviceLimitProvider platformLimit;

    /** Who changed the value, from what to what, written in the same transaction. */
    private final OrganizationTrustedDevicesAuditRepository audit;

    /** Time of the audit rows. */
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param permissionService snapshot of what the actor may do
     * @param organizationRepository organization rows that carry the value
     * @param limitProvider the platform limit
     * @param auditRepository the audit of the changes
     * @param timeSource time of the audit rows
     */
    public OrganizationTrustedDevicesSettingsService(EffectivePermissionService permissionService,
                                                     OrganizationRepository organizationRepository,
                                                     TrustedDeviceLimitProvider limitProvider,
                                                     OrganizationTrustedDevicesAuditRepository auditRepository,
                                                     Clock timeSource) {
        this.permissions = permissionService;
        this.organizations = organizationRepository;
        this.platformLimit = limitProvider;
        this.audit = auditRepository;
        this.clock = timeSource;
    }

    /**
     * Reads the limit of the actor's organization.
     *
     * @param actorId the signed-in person
     * @return the organization and the limit in force
     */
    @Transactional(readOnly = true)
    public OrganizationTrustedDevicesSettingResponse mine(UUID actorId) {
        UUID organizationId = authorizedOrganizationId(actorId, UsersPermissions.ORGANIZATION_READ);
        return view(organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound));
    }

    /**
     * Changes the limit of the actor's organization.
     *
     * @param actorId the signed-in person
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @Transactional
    public OrganizationTrustedDevicesSettingResponse updateMine(UUID actorId, TrustedDevicesSetting request) {
        return change(actorId, authorizedOrganizationId(actorId, UsersPermissions.ORGANIZATION_WRITE), request);
    }

    /**
     * Reads the limit of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @return the organization and the limit in force
     */
    @Transactional(readOnly = true)
    public OrganizationTrustedDevicesSettingResponse platform(UUID actorId, UUID organizationId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        return view(organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound));
    }

    /**
     * Changes the limit of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @Transactional
    public OrganizationTrustedDevicesSettingResponse updatePlatform(UUID actorId, UUID organizationId,
                                                                    TrustedDevicesSetting request) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        return change(actorId, organizationId, request);
    }

    /**
     * Both routes lock the row, so two changes of the same organization are serialized and each
     * audit row carries the value the other one left. Saving the value already stored writes nothing.
     *
     * @param actorId the person making the change
     * @param organizationId the organization changed
     * @param request the new limit
     * @return the organization and the limit in force
     */
    private OrganizationTrustedDevicesSettingResponse change(UUID actorId, UUID organizationId,
                                                             TrustedDevicesSetting request) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        Integer previous = organization.getTrustedDevicesMax();
        int next = request.trustedDevicesMax();
        if (!Objects.equals(previous, next)) {
            organization.setTrustedDevicesMax(next);
            organizations.save(organization);
            String traceparent = MDCTraceContext.traceparent();
            String traceId = traceparent == null ? null : traceparent.split("-", -1)[1];
            audit.save(OrganizationTrustedDevicesAuditEntry.of(organizationId, actorId, previous, next,
                    traceId, MDCTraceContext.requestId(), clock.instant()));
        }
        return view(organization);
    }

    private UUID authorizedOrganizationId(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() == null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
        return actor.organizationId();
    }

    private void requirePlatformPermission(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() != null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
    }

    private OrganizationTrustedDevicesSettingResponse view(Organization organization) {
        Integer own = organization.getTrustedDevicesMax();
        return new OrganizationTrustedDevicesSettingResponse(organization.getId(),
                own == null ? platformLimit.maxDevices() : own);
    }
}
