package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrantAudit;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrantAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccessChanged;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantPermissionChecker;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupportGrantServiceTest {

    private final SupportGrantRepository grants = mock(SupportGrantRepository.class);
    private final SupportGrantAuditRepository audits = mock(SupportGrantAuditRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final SupportGrantPermissionChecker permissions = mock(SupportGrantPermissionChecker.class);
    private final ApplicationEventPublisher accessEvents = mock(ApplicationEventPublisher.class);
    private final User platformUser = User.createAdmin("Support", "Operator", "support@example.test",
            "encoded", "v1");
    private final UUID platformUserId = platformUser.getId();
    private final Organization organization = Organization.create("tup", "TUP");
    private final UUID organizationId = organization.getId();
    private final UUID grantId = UUID.randomUUID();
    private final SupportGrantService service = new SupportGrantService(grants, audits, users, organizations,
            ephemeral, permissions, accessEvents);

    @BeforeEach
    void setUp() {
        when(users.findByIdAndDeletedAtIsNull(platformUserId)).thenReturn(Optional.of(platformUser));
        when(organizations.findById(organizationId)).thenReturn(Optional.of(organization));
    }

    @Test
    void creates_a_bounded_grant_and_records_creation_audit() {
        when(grants.saveAndFlush(any(SupportGrant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SupportGrant created = service.create(platformUserId, platformUserId, organizationId,
                "INC-42 production incident", 3600);

        assertThat(created.getPlatformUserId()).isEqualTo(platformUserId);
        assertThat(created.getOrganizationId()).isEqualTo(organizationId);
        assertThat(created.getReason()).isEqualTo("INC-42 production incident");
        assertThat(Duration.between(created.getCreatedAt(), created.getExpiresAt())).isEqualTo(Duration.ofHours(1));
        ArgumentCaptor<SupportGrantAudit> audit = ArgumentCaptor.forClass(SupportGrantAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(SupportGrantAuditAction.CREATED);
        verify(permissions).requireManage(platformUserId);
        verifyPermissionChange("support-grant-created");
    }

    @Test
    void support_session_uses_the_auth_boundary_and_keeps_the_grant_scope() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-43",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(2)));
        UUID sessionId = UUID.randomUUID();
        Duration lifetime = Duration.ofMinutes(25);
        String previousBrowserSessionId = UUID.randomUUID().toString();
        ClientContext context = new ClientContext("192.0.2.10", "test-agent");
        when(grants.findByIdAndPlatformUserIdForUpdate(grant.getId(), platformUserId))
                .thenReturn(Optional.of(grant));
        when(ephemeral.supportSessionLifetime(any(Duration.class))).thenReturn(lifetime);
        when(ephemeral.issueSupportSession(any(EphemeralTokenService.SupportSessionRequest.class)))
                .thenReturn("signed-support-token");

        var issued = service.issueSession(platformUserId, grant.getId(), context, previousBrowserSessionId);

        assertThat(issued.accessToken()).isEqualTo("signed-support-token");
        assertThat(issued.lifetime()).isEqualTo(lifetime);
        assertThat(grant.getSupportSessionId()).isNotNull();
        assertThat(grant.getSupportSessionUntil()).isBeforeOrEqualTo(grant.getExpiresAt());
        verify(ephemeral).supportSessionLifetime(any(Duration.class));
        ArgumentCaptor<EphemeralTokenService.SupportSessionRequest> request =
                ArgumentCaptor.forClass(EphemeralTokenService.SupportSessionRequest.class);
        verify(ephemeral).issueSupportSession(request.capture());
        assertThat(request.getValue().userId()).isEqualTo(platformUserId);
        assertThat(request.getValue().roles()).isEqualTo(java.util.List.of(Role.ADMIN));
        assertThat(request.getValue().organizationId()).isEqualTo(organizationId);
        assertThat(request.getValue().sessionId()).isEqualTo(grant.getSupportSessionId());
        assertThat(request.getValue().lifetime()).isEqualTo(lifetime);
        assertThat(request.getValue().context()).isEqualTo(context);
        verify(ephemeral).revokeSessionAndFamily(platformUserId, previousBrowserSessionId);
        ArgumentCaptor<SupportGrantAudit> audit = ArgumentCaptor.forClass(SupportGrantAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(SupportGrantAuditAction.USED);
        verify(permissions).requireUse(platformUserId, organizationId);
        verifyPermissionChange("support-session-started");
    }

    @Test
    void missing_grant_is_hidden_as_not_found_and_does_not_issue_a_session() {
        when(grants.findByIdAndPlatformUserIdForUpdate(grantId, platformUserId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.issueSession(platformUserId, grantId, ClientContext.NONE, null))
                .isInstanceOf(ApiException.class);

        verify(ephemeral, never()).issueSupportSession(any());
        verify(permissions, never()).requireUse(any(), any());
    }

    @Test
    void switching_to_a_second_grant_revokes_the_current_browser_session() {
        SupportGrant nextGrant = SupportGrant.create(platformUserId, organizationId, "INC-45",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(2)));
        UUID currentSupportSession = UUID.randomUUID();
        UUID previousSessionForNextGrant = UUID.randomUUID();
        String currentBrowserSid = currentSupportSession.toString();
        SupportGrant currentGrant = SupportGrant.create(platformUserId, organizationId, "INC-44A",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(2)));
        currentGrant.replaceSession(currentSupportSession, Instant.now().plus(Duration.ofMinutes(20)));
        nextGrant.replaceSession(previousSessionForNextGrant, Instant.now().plus(Duration.ofMinutes(20)));
        when(grants.findByIdAndPlatformUserIdForUpdate(nextGrant.getId(), platformUserId))
                .thenReturn(Optional.of(nextGrant));
        when(grants.findByPlatformUserIdAndSupportSessionIdForUpdate(platformUserId, currentSupportSession))
                .thenReturn(Optional.of(currentGrant));
        when(ephemeral.supportSessionLifetime(any(Duration.class))).thenReturn(Duration.ofMinutes(20));
        when(ephemeral.issueSupportSession(any(EphemeralTokenService.SupportSessionRequest.class)))
                .thenReturn("second-support-token");

        service.issueSession(platformUserId, nextGrant.getId(), ClientContext.NONE, currentBrowserSid);

        verify(ephemeral).revokeSessionAndFamily(platformUserId, currentBrowserSid);
        verify(ephemeral).deleteSession(platformUserId, previousSessionForNextGrant.toString());
        assertThat(currentGrant.getSupportSessionId()).isNull();
        assertThat(nextGrant.getSupportSessionId()).isNotEqualTo(previousSessionForNextGrant);
    }

    @Test
    void ending_support_closes_the_browser_session_and_returns_to_platform_login() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-46",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(1)));
        UUID supportSessionId = UUID.randomUUID();
        grant.replaceSession(supportSessionId, Instant.now().plus(Duration.ofMinutes(10)));
        when(grants.findByPlatformUserIdAndSupportSessionIdForUpdate(platformUserId, supportSessionId))
                .thenReturn(Optional.of(grant));

        service.endSupportSession(platformUserId, supportSessionId.toString());

        assertThat(grant.getSupportSessionId()).isNull();
        verify(ephemeral).revokeSessionAndFamily(platformUserId, supportSessionId.toString());
        verify(audits, never()).save(any(SupportGrantAudit.class));
        verifyPermissionChange("support-session-ended");
    }

    @Test
    void active_grant_lookup_requires_the_exact_user_organization_and_browser_session() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-47",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(1)));
        UUID sessionId = UUID.randomUUID();
        grant.replaceSession(sessionId, Instant.now().plus(Duration.ofMinutes(20)));
        when(grants.findByPlatformUserIdAndOrganizationIdAndSupportSessionIdForUpdate(
                platformUserId, organizationId, sessionId)).thenReturn(Optional.of(grant));

        var current = service.currentGrant(platformUserId, organizationId, sessionId);

        assertThat(current.grantId()).isEqualTo(grant.getId());
        assertThat(current.expiresAt()).isEqualTo(grant.getExpiresAt());
        verifyAuditAction(SupportGrantAuditAction.CHECKED);
    }

    @Test
    void current_permission_lookup_accepts_an_active_grant_and_audits_the_check() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-49",
                platformUserId, Instant.now().minus(Duration.ofMinutes(10)), Instant.now().plus(Duration.ofHours(1)));
        when(grants.findAllByPlatformUserIdAndOrganizationIdForUpdate(platformUserId, organizationId))
                .thenReturn(List.of(grant));

        var current = service.currentPermissionGrant(platformUserId, organizationId);

        assertThat(current.grantId()).isEqualTo(grant.getId());
        assertThat(current.organizationId()).isEqualTo(organizationId);
        verifyAuditAction(SupportGrantAuditAction.CHECKED);
    }

    @Test
    void current_permission_lookup_rejects_an_expired_grant_and_audits_the_denial() {
        SupportGrant expired = SupportGrant.create(platformUserId, organizationId, "INC-50",
                platformUserId, Instant.now().minus(Duration.ofHours(2)), Instant.now().minus(Duration.ofHours(1)));
        when(grants.findAllByPlatformUserIdAndOrganizationIdForUpdate(platformUserId, organizationId))
                .thenReturn(List.of(expired));

        assertThatThrownBy(() -> service.currentPermissionGrant(platformUserId, organizationId))
                .isInstanceOf(ApiException.class);

        verifyAuditAction(SupportGrantAuditAction.DENIED);
    }

    @Test
    void current_permission_lookup_rejects_a_revoked_grant_and_audits_the_denial() {
        SupportGrant revoked = SupportGrant.create(platformUserId, organizationId, "INC-51",
                platformUserId, Instant.now().minus(Duration.ofMinutes(10)), Instant.now().plus(Duration.ofHours(1)));
        revoked.revoke(platformUserId, Instant.now());
        when(grants.findAllByPlatformUserIdAndOrganizationIdForUpdate(platformUserId, organizationId))
                .thenReturn(List.of(revoked));

        assertThatThrownBy(() -> service.currentPermissionGrant(platformUserId, organizationId))
                .isInstanceOf(ApiException.class);

        verifyAuditAction(SupportGrantAuditAction.DENIED);
    }

    @Test
    void an_absent_or_expired_grant_uses_the_uniform_not_found_response() {
        UUID sessionId = UUID.randomUUID();
        SupportGrant expired = SupportGrant.create(platformUserId, organizationId, "INC-48",
                platformUserId, Instant.now().minus(Duration.ofHours(2)), Instant.now().minus(Duration.ofHours(1)));
        expired.replaceSession(sessionId, Instant.now().minus(Duration.ofMinutes(1)));
        when(grants.findByPlatformUserIdAndOrganizationIdAndSupportSessionIdForUpdate(
                platformUserId, organizationId, sessionId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.currentGrant(platformUserId, organizationId, sessionId))
                .isInstanceOf(ApiException.class);

        when(grants.findByPlatformUserIdAndOrganizationIdAndSupportSessionIdForUpdate(
                platformUserId, organizationId, sessionId)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.currentGrant(platformUserId, organizationId, sessionId))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void revoking_a_grant_deletes_its_current_session_and_records_audit() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-44",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(1)));
        UUID sessionId = UUID.randomUUID();
        grant.replaceSession(sessionId, Instant.now().plus(Duration.ofMinutes(10)));
        when(grants.findByIdForUpdate(grant.getId())).thenReturn(Optional.of(grant));

        service.revoke(platformUserId, grant.getId());

        assertThat(grant.getRevokedAt()).isNotNull();
        assertThat(grant.getSupportSessionId()).isNull();
        verify(ephemeral).deleteSession(platformUserId, sessionId.toString());
        ArgumentCaptor<SupportGrantAudit> audit = ArgumentCaptor.forClass(SupportGrantAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(SupportGrantAuditAction.REVOKED);
        verifyPermissionChange("support-grant-revoked");
    }

    private void verifyPermissionChange(String operation) {
        ArgumentCaptor<AccessChanged> change = ArgumentCaptor.forClass(AccessChanged.class);
        verify(accessEvents).publishEvent(change.capture());
        assertThat(change.getValue().scope()).isEqualTo(AccessChanged.Scope.USER);
        assertThat(change.getValue().userId()).isEqualTo(platformUserId);
        assertThat(change.getValue().organizationId()).isEqualTo(organizationId);
        assertThat(change.getValue().actorId()).isEqualTo(platformUserId);
        assertThat(change.getValue().operation()).isEqualTo(operation);
    }

    private void verifyAuditAction(SupportGrantAuditAction action) {
        ArgumentCaptor<SupportGrantAudit> audit = ArgumentCaptor.forClass(SupportGrantAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(action);
        assertThat(audit.getValue().getOrganizationId()).isEqualTo(organizationId);
    }
}
