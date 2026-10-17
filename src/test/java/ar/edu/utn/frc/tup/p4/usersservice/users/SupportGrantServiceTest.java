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
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantPermissionChecker;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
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
    private final User platformUser = User.createAdmin("Support", "Operator", "support@example.test",
            "encoded", "v1");
    private final UUID platformUserId = platformUser.getId();
    private final Organization organization = Organization.create("tup", "TUP");
    private final UUID organizationId = organization.getId();
    private final UUID grantId = UUID.randomUUID();
    private final SupportGrantService service = new SupportGrantService(grants, audits, users, organizations,
            ephemeral, permissions);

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
    }

    @Test
    void support_session_uses_the_auth_boundary_and_keeps_the_grant_scope() {
        SupportGrant grant = SupportGrant.create(platformUserId, organizationId, "INC-43",
                platformUserId, Instant.now(), Instant.now().plus(Duration.ofHours(2)));
        UUID sessionId = UUID.randomUUID();
        Duration lifetime = Duration.ofMinutes(25);
        ClientContext context = new ClientContext("192.0.2.10", "test-agent");
        when(grants.findByIdAndPlatformUserIdForUpdate(grant.getId(), platformUserId))
                .thenReturn(Optional.of(grant));
        when(ephemeral.supportSessionLifetime(any(Duration.class))).thenReturn(lifetime);
        when(ephemeral.issueSupportSession(any(EphemeralTokenService.SupportSessionRequest.class)))
                .thenReturn("signed-support-token");

        var issued = service.issueSession(platformUserId, grant.getId(), context);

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
        ArgumentCaptor<SupportGrantAudit> audit = ArgumentCaptor.forClass(SupportGrantAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(SupportGrantAuditAction.USED);
        verify(permissions).requireUse(platformUserId, organizationId);
    }

    @Test
    void missing_grant_is_hidden_as_not_found_and_does_not_issue_a_session() {
        when(grants.findByIdAndPlatformUserIdForUpdate(grantId, platformUserId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.issueSession(platformUserId, grantId, ClientContext.NONE))
                .isInstanceOf(ApiException.class);

        verify(ephemeral, never()).issueSupportSession(any());
        verify(permissions, never()).requireUse(any(), any());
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
    }
}
