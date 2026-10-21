package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.RedisOrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.staff.StaffNotificationAdapter;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationManagementAuditEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationManagementAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationEmailDomainAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

/** End-to-end authorization, idempotency, invitation redemption and lifecycle checks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformOrganizationApiIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired UserPackAssignmentRepository assignments;
    @Autowired PermissionPackRepository packs;
    @Autowired StaffInvitationRepository invitations;
    @Autowired OrganizationManagementAuditRepository organizationAudit;
    @Autowired OrganizationEmailDomainAuditRepository domainAudit;
    @Autowired OutboxRepository outbox;
    @Autowired StaffInvitationTokenService invitationTokens;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired FactoryPackSeeder seeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired ObjectMapper mapper;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean StaffNotificationAdapter notifications;
    @Value("${users.front-url}") String frontendUrl;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void createPermissionCanProvisionAndRetryRecoversWithoutDuplicateInvitation() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        String email = email();
        String body = createBody(slug, "Organization " + slug, email);

        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations", body);
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode first = mapper.readTree(created.body());
        String organizationId = first.path("id").asText();
        String invitationId = first.path("initial_admin_invitation_id").asText();
        assertThat(first.path("initial_admin_invitation").path("role").asText()).isEqualTo("ADMIN");
        assertThat(first.path("initial_admin_invitation").path("email").asText()).isEqualTo(email);
        assertThat(first.toString()).doesNotContain("token");
        assertThat(administratorAssignments(UUID.fromString(organizationId))).isZero();
        JsonNode createdEvent = mapper.readTree(findOutboxEvent(UUID.fromString(organizationId),
                "ORGANIZATION_CREATED").getPayload());
        assertThat(createdEvent.path("payload").path("slug").asText()).isEqualTo(slug);

        HttpResponse<String> retried = call(actor, "POST", "/api/users/platform/organizations", body);
        assertThat(retried.statusCode()).isEqualTo(200);
        JsonNode second = mapper.readTree(retried.body());
        assertThat(second.path("id").asText()).isEqualTo(organizationId);
        assertThat(second.path("initial_admin_invitation_id").asText()).isEqualTo(invitationId);
        assertThat(invitations.findAll().stream().filter(item -> item.getId().toString().equals(invitationId)).toList())
                .hasSize(1);
        assertThat(outbox.findAll().stream().filter(item -> item.getAggregateId().toString().equals(organizationId))
                .filter(item -> item.getEventType().equals("ORGANIZATION_CREATED")).toList()).hasSize(1);
    }

    @Test
    void anExistingOrganizationWithoutAnInvitationCanBeRecovered() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        Organization partial = organizations.saveAndFlush(Organization.create(slug, "Partial " + slug));

        HttpResponse<String> recovered = call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug, partial.getName(), email()));

        assertThat(recovered.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(recovered.body()).path("initial_admin_invitation_id").asText()).isNotBlank();
        assertThat(organizations.findById(partial.getId()).orElseThrow().getInitialAdminInvitationId()).isNotNull();
        assertThat(mapper.readTree(findOutboxEvent(partial.getId(), "ORGANIZATION_CREATED").getPayload())
                .path("payload").path("organization_id").asText()).isEqualTo(partial.getId().toString());
        assertThat(organizationAudit.findAll().stream().filter(row -> row.getOrganizationId().equals(partial.getId()))
                .map(OrganizationManagementAuditEntry::getAction).toList())
                .contains("ORGANIZATION_CREATED", "INITIAL_ADMIN_INVITED");
    }

    @Test
    void organizationDomainsAreNormalizedReturnedAuditedAndCannotInvalidateThePendingAdmin() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write", "platform.organization.read"));
        String slug = slug();
        String domainAdmin = "admin-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBodyWithDomains(slug, "Domain org", domainAdmin, "Example.edu", "example.edu"));

        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode response = mapper.readTree(created.body());
        UUID organizationId = UUID.fromString(response.path("id").asText());
        assertThat(response.path("allowed_email_domains").toString()).isEqualTo("[\"example.edu\"]");
        assertThat(mapper.readTree(findOutboxEvent(organizationId, "ORGANIZATION_CREATED").getPayload())
                .path("payload").path("allowed_email_domains").toString()).isEqualTo("[\"example.edu\"]");

        HttpResponse<String> detail = call(actor, "GET", "/api/users/platform/organizations/" + organizationId, null);
        assertThat(mapper.readTree(detail.body()).path("allowed_email_domains").toString())
                .isEqualTo("[\"example.edu\"]");
        HttpResponse<String> page = call(actor, "GET", "/api/users/platform/organizations?page=0&size=100", null);
        assertThat(mapper.readTree(page.body()).path("items").findValuesAsText("id"))
                .contains(organizationId.toString());

        HttpResponse<String> invalidReplacement = call(actor, "PUT", "/api/users/platform/organizations/"
                + organizationId + "/allowed-email-domains", "{\"allowed_email_domains\":[\"other.edu\"]}");
        assertProblem(invalidReplacement, 409, "permission-conflict");
        detail = call(actor, "GET", "/api/users/platform/organizations/" + organizationId, null);
        assertThat(mapper.readTree(detail.body()).path("allowed_email_domains").toString())
                .isEqualTo("[\"example.edu\"]");

        long previousAuditCount = domainAudit.count();
        HttpResponse<String> replacement = call(actor, "PUT", "/api/users/platform/organizations/"
                + organizationId + "/allowed-email-domains",
                "{\"allowed_email_domains\":[\"other.edu\",\"example.edu\"]}");
        assertThat(replacement.statusCode()).isEqualTo(204);
        detail = call(actor, "GET", "/api/users/platform/organizations/" + organizationId, null);
        assertThat(mapper.readTree(detail.body()).path("allowed_email_domains").toString())
                .isEqualTo("[\"example.edu\",\"other.edu\"]");
        assertThat(domainAudit.count()).isEqualTo(previousAuditCount + 1);

        User organizationAdmin = account(organizationId, Role.ADMIN);
        initialPacks.give(organizationAdmin.getId(), FactoryPack.ORG_ADMIN);
        HttpResponse<String> mine = call(organizationAdmin.getId(), "GET",
                "/api/users/me/organization/allowed-email-domains", null);
        assertThat(mine.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(mine.body()).path("allowed_email_domains").toString())
                .isEqualTo("[\"example.edu\",\"other.edu\"]");
    }

    @Test
    void initialAdministratorMustMatchConfiguredOrganizationDomain() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBodyWithDomains(slug(), "Domain restricted org", "admin-" + UUID.randomUUID() + "@gmail.com",
                        "example.edu"));

        assertProblem(created, 403, "email-not-whitelisted");
        assertThat(organizations.findAll().stream().noneMatch(organization ->
                organization.getName().equals("Domain restricted org"))).isTrue();
    }

    @Test
    void manualAdminCreationEnforcesOrganizationDomainsAndLeavesAnEmptyListUnrestricted() throws Exception {
        UUID platformActor = platformAccount(Set.of("platform.organization.write"));
        String restrictedSlug = slug();
        String initialAdminEmail = "initial-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> restrictedCreated = call(platformActor, "POST", "/api/users/platform/organizations",
                createBodyWithDomains(restrictedSlug, "Restricted " + restrictedSlug, initialAdminEmail,
                        "example.edu"));
        assertThat(restrictedCreated.statusCode()).isEqualTo(201);
        UUID restrictedOrganizationId = UUID.fromString(mapper.readTree(restrictedCreated.body())
                .path("id").asText());
        User restrictedAdmin = account(restrictedOrganizationId, Role.ADMIN);
        initialPacks.give(restrictedAdmin.getId(), FactoryPack.ORG_ADMIN);

        String foreignEmail = "manual-" + UUID.randomUUID() + "@gmail.com";
        HttpResponse<String> rejected = callInOrganization(restrictedAdmin.getId(), restrictedOrganizationId,
                "POST", "/api/users", createUserBody(foreignEmail));
        assertProblem(rejected, 403, "email-not-whitelisted");
        assertThat(users.findByOrganizationIdAndEmailIn(restrictedOrganizationId, List.of(foreignEmail))).isEmpty();

        String allowedEmail = "manual-" + UUID.randomUUID() + "@example.edu";
        HttpResponse<String> accepted = callInOrganization(restrictedAdmin.getId(), restrictedOrganizationId,
                "POST", "/api/users", createUserBody(allowedEmail));
        assertThat(accepted.statusCode()).isEqualTo(200);
        UUID acceptedId = UUID.fromString(mapper.readTree(accepted.body()).path("id").asText());
        assertThat(users.findById(acceptedId).orElseThrow().getOrganizationId()).isEqualTo(restrictedOrganizationId);

        String openSlug = slug();
        HttpResponse<String> openCreated = call(platformActor, "POST", "/api/users/platform/organizations",
                createBody(openSlug, "Open " + openSlug, email()));
        assertThat(openCreated.statusCode()).isEqualTo(201);
        UUID openOrganizationId = UUID.fromString(mapper.readTree(openCreated.body()).path("id").asText());
        JsonNode openDomains = mapper.readTree(openCreated.body()).path("allowed_email_domains");
        assertThat(openDomains.isArray()).isTrue();
        assertThat(openDomains).isEmpty();
        User openAdmin = account(openOrganizationId, Role.ADMIN);
        initialPacks.give(openAdmin.getId(), FactoryPack.ORG_ADMIN);

        String unrestrictedEmail = "manual-" + UUID.randomUUID() + "@gmail.com";
        HttpResponse<String> unrestricted = callInOrganization(openAdmin.getId(), openOrganizationId,
                "POST", "/api/users", createUserBody(unrestrictedEmail));
        assertThat(unrestricted.statusCode()).isEqualTo(200);
        UUID unrestrictedId = UUID.fromString(mapper.readTree(unrestricted.body()).path("id").asText());
        assertThat(users.findById(unrestrictedId).orElseThrow().getOrganizationId()).isEqualTo(openOrganizationId);
    }

    @Test
    void listAndLifecycleUseSeparatePlatformPermissionsAndRejectOrganizationAccounts() throws Exception {
        UUID creator = platformAccount(Set.of("platform.organization.write"));
        HttpResponse<String> created = call(creator, "POST", "/api/users/platform/organizations",
                createBody(slug(), "Org", email()));
        UUID organizationId = UUID.fromString(mapper.readTree(created.body()).path("id").asText());

        assertProblem(call(creator, "GET", "/api/users/platform/organizations?page=0&size=20", null), 403,
                "access-denied");
        assertProblem(call(creator, "POST", "/api/users/platform/organizations/" + organizationId + "/suspend", null),
                403, "access-denied");

        UUID reader = platformAccount(Set.of("platform.organization.read"));
        HttpResponse<String> page = call(reader, "GET", "/api/users/platform/organizations?page=0&size=20", null);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(page.body()).path("items").isArray()).isTrue();
        HttpResponse<String> detail = call(reader, "GET", "/api/users/platform/organizations/" + organizationId, null);
        assertThat(detail.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(detail.body()).path("id").asText()).isEqualTo(organizationId.toString());
        assertProblem(call(reader, "GET", "/api/users/platform/organizations/" + UUID.randomUUID(), null), 404,
                "route-not-found");

        UUID org = organizations.saveAndFlush(Organization.create(slug(), "Member org")).getId();
        User organizationAdmin = account(org, Role.ADMIN);
        initialPacks.give(organizationAdmin.getId(), FactoryPack.ORG_ADMIN);
        assertProblem(call(organizationAdmin.getId(), "GET", "/api/users/platform/organizations", null), 403,
                "access-denied");
    }

    @Test
    void lifecycleWritesRedisStatusAuditAndPermissionInvalidationOutboxEvent() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write", "platform.organization.read",
                "platform.organization.suspend"));
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug(), "Lifecycle org", email()));
        UUID organizationId = UUID.fromString(mapper.readTree(created.body()).path("id").asText());

        assertThat(call(actor, "POST", "/api/users/platform/organizations/" + organizationId + "/suspend", null)
                .statusCode()).isEqualTo(204);
        assertThat(organizations.findById(organizationId).orElseThrow().getStatus())
                .isEqualTo(Organization.Status.SUSPENDED);
        assertThat(redis.opsForValue().get(RedisOrganizationStatusStore.key(organizationId))).isEqualTo("SUSPENDED");
        JsonNode invalidation = mapper.readTree(findOutboxEvent(organizationId, "PERMISSIONS_CHANGED").getPayload());
        assertThat(invalidation.path("payload").path("scope").asText()).isEqualTo("organization");
        assertThat(mapper.readTree(findOutboxEvent(organizationId, "ORGANIZATION_SUSPENDED").getPayload())
                .path("payload").path("status").asText()).isEqualTo("SUSPENDED");
        assertThat(organizationAudit.findAll().stream().filter(row -> row.getOrganizationId().equals(organizationId))
                .map(OrganizationManagementAuditEntry::getAction).toList()).contains("SUSPENDED");

        assertThat(call(actor, "POST", "/api/users/platform/organizations/" + organizationId + "/reactivate", null)
                .statusCode()).isEqualTo(204);
        assertThat(redis.opsForValue().get(RedisOrganizationStatusStore.key(organizationId))).isEqualTo("ACTIVE");
        assertThat(mapper.readTree(findOutboxEvent(organizationId, "ORGANIZATION_REACTIVATED").getPayload())
                .path("payload").path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void invitationRedemptionRevalidatesTheActorAndGivesTheExplicitOrgAdminPack() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        String email = email();
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug(), "Invited org", email));
        JsonNode response = mapper.readTree(created.body());
        UUID organizationId = UUID.fromString(response.path("id").asText());
        UUID invitationId = UUID.fromString(response.path("initial_admin_invitation_id").asText());
        var invitation = invitations.findById(invitationId).orElseThrow();

        String token = invitationToken(invitationId, organizationId, email);
        String organizationSlug = organizations.findById(organizationId).orElseThrow().getSlug();
        HttpResponse<String> opened = call(null, "POST", "/api/users/public/staff-invitations/peek", """
                {"token":"%s","organization_slug":"%s"}
                """.formatted(token, organizationSlug));
        assertThat(opened.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(opened.body()).path("role").asText()).isEqualTo("ADMIN");
        assertThat(mapper.readTree(opened.body()).path("next_step").asText()).isEqualTo("register");

        HttpResponse<String> registered = call(null, "POST", "/api/users/public/staff-invitations/register", """
                {"token":"%s","first_names":"First","last_names":"Admin",
                 "password":"ValidPassphrase-123!","password_confirmation":"ValidPassphrase-123!",
                 "terms_version":"v1.0.0","organization_slug":"%s"}
                """.formatted(token, organizationSlug));
        assertThat(registered.statusCode()).isEqualTo(200);
        String otpKey = "invit:staff:otp:" + organizationId + ":" + invitation.getWhitelistEntryId();
        String code = ephemeral.find(otpKey).orElseThrow();
        HttpResponse<String> verified = call(null, "POST", "/api/users/public/staff-invitations/verify-otp", """
                {"token":"%s","code":"%s","organization_slug":"%s"}
                """.formatted(token, code, organizationSlug));
        assertThat(verified.statusCode()).isEqualTo(200);
        JsonNode verifiedBody = mapper.readTree(verified.body());
        assertThat(verifiedBody.path("next_step").asText()).isEqualTo("portal");
        assertThat(verifiedBody.path("expires_in").isNumber()).isTrue();
        assertThat(verified.headers().allValues("Set-Cookie")).anyMatch(value -> value.startsWith("fu_at="));

        User firstAdmin = users.findByOrganizationIdAndEmailIn(organizationId, java.util.List.of(email)).get(0);
        assertThat(firstAdmin.getOrganizationId()).isEqualTo(organizationId);
        assertThat(firstAdmin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(firstAdmin.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(firstAdmin.isEmailVerified()).isTrue();
        UUID orgAdminPack = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ORG_ADMIN").orElseThrow().getId();
        assertThat(assignments.findByUserId(firstAdmin.getId())).anyMatch(row -> row.getPackId().equals(orgAdminPack));

        assertProblem(call(null, "POST", "/api/users/public/staff-invitations/peek", """
                {"token":"%s","organization_slug":"%s"}
                """.formatted(token, organizationSlug)), 404, "invalid-invitation");
    }

    @Test
    void redemptionIsRejectedWhenTheInviterLostCreatePermissionAfterEnqueue() throws Exception {
        UUID actor = platformAccount(Set.of("platform.organization.write"));
        String email = email();
        HttpResponse<String> created = call(actor, "POST", "/api/users/platform/organizations",
                createBody(slug(), "Queued org", email));
        JsonNode response = mapper.readTree(created.body());
        UUID organizationId = UUID.fromString(response.path("id").asText());
        UUID invitationId = UUID.fromString(response.path("initial_admin_invitation_id").asText());
        var invitation = invitations.findById(invitationId).orElseThrow();
        String token = invitationToken(invitationId, organizationId, email);
        String organizationSlug = organizations.findById(organizationId).orElseThrow().getSlug();

        assertThat(call(null, "POST", "/api/users/public/staff-invitations/register", """
                {"token":"%s","first_names":"First","last_names":"Admin",
                 "password":"ValidPassphrase-123!","password_confirmation":"ValidPassphrase-123!",
                 "terms_version":"v1.0.0","organization_slug":"%s"}
                """.formatted(token, organizationSlug)).statusCode()).isEqualTo(200);
        String code = ephemeral.find("invit:staff:otp:" + organizationId + ":" + invitation.getWhitelistEntryId())
                .orElseThrow();
        grants.deleteById(new UserPermissionGrant.Key(actor, "platform.organization.write"));

        HttpResponse<String> verified = call(null, "POST", "/api/users/public/staff-invitations/verify-otp", """
                {"token":"%s","code":"%s","organization_slug":"%s"}
                """.formatted(token, code, organizationSlug));

        assertProblem(verified, 403, "access-denied");
        assertThat(users.findByOrganizationIdAndEmailIn(organizationId, java.util.List.of(email))).isEmpty();
        assertThat(organizations.findById(organizationId).orElseThrow().getInitialAdminInvitationId())
                .isEqualTo(invitationId);
    }

    @Test
    void aNewAuthorizedPlatformActorCanRecoverAnInviteQueuedByAnActorWhoLostPermission() throws Exception {
        UUID firstActor = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        String email = email();
        String body = createBody(slug, "Recovered invite", email);
        HttpResponse<String> created = call(firstActor, "POST", "/api/users/platform/organizations", body);
        JsonNode first = mapper.readTree(created.body());
        UUID organizationId = UUID.fromString(first.path("id").asText());
        UUID oldInvitationId = UUID.fromString(first.path("initial_admin_invitation_id").asText());
        grants.deleteById(new UserPermissionGrant.Key(firstActor, "platform.organization.write"));

        UUID secondActor = platformAccount(Set.of("platform.organization.write"));
        HttpResponse<String> recovered = call(secondActor, "POST", "/api/users/platform/organizations", body);

        assertThat(recovered.statusCode()).isEqualTo(200);
        UUID newInvitationId = UUID.fromString(mapper.readTree(recovered.body())
                .path("initial_admin_invitation_id").asText());
        assertThat(newInvitationId).isNotEqualTo(oldInvitationId);
        assertThat(invitations.findById(oldInvitationId).orElseThrow().isLive()).isFalse();
        assertThat(invitations.findById(newInvitationId).orElseThrow().getInviterId()).isEqualTo(secondActor);
        assertThat(organizations.findById(organizationId).orElseThrow().getInitialAdminInvitationId())
                .isEqualTo(newInvitationId);
    }

    private long administratorAssignments(UUID organizationId) {
        UUID packId = packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull("ORG_ADMIN").orElseThrow().getId();
        return assignments.findUserIdsByPackId(packId).stream().filter(userId -> users.findById(userId)
                .map(User::getOrganizationId).filter(organizationId::equals).isPresent()).count();
    }

    private String invitationToken(UUID invitationId, UUID organizationId, String email) {
        org.mockito.ArgumentCaptor<String> link = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(notifications).staffInvitationIssued(eq(invitationId), eq(organizationId), eq(email), eq(Role.ADMIN),
                any(), link.capture(), any());
        String rawLink = link.getValue();
        String slug = organizations.findById(organizationId).orElseThrow().getSlug();
        String prefix = frontendUrl + "/o/" + slug + "/staff-invitation#token=";
        assertThat(rawLink).startsWith(prefix);
        String token = rawLink.substring(prefix.length());
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        return token;
    }

    private UUID platformAccount(Set<String> permissions) {
        UUID id = account(null, Role.ADMIN).getId();
        for (String permission : permissions) {
            grants.saveAndFlush(UserPermissionGrant.of(id, permission, UserPermissionGrant.Effect.ALLOW, null,
                    Instant.now()));
        }
        return id;
    }

    private User account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                email(), "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private HttpResponse<String> call(UUID caller, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher);
        if (caller != null) {
            request.header(IdentityHeaders.PRINCIPAL_TYPE, "user").header(IdentityHeaders.USER_ID, caller.toString())
                    .header(IdentityHeaders.USER_ROLES, "ADMIN");
        }
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, "application/json");
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> callInOrganization(UUID caller, UUID organizationId, String method, String path,
                                                    String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher)
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN")
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response, int status, String typeSuffix) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("")).startsWith("application/problem+json");
        assertThat(mapper.readTree(response.body()).path("type").asText()).endsWith(typeSuffix);
    }

    private static String createBody(String slug, String name, String email) {
        return "{\"slug\":\"" + slug + "\",\"name\":\"" + name
                + "\",\"initial_admin_email\":\"" + email + "\"}";
    }

    private static String createBodyWithDomains(String slug, String name, String email, String... domains) {
        return "{\"slug\":\"" + slug + "\",\"name\":\"" + name
                + "\",\"initial_admin_email\":\"" + email + "\",\"allowed_email_domains\":[\""
                + String.join("\",\"", domains) + "\"]}";
    }

    private static String createUserBody(String email) {
        return "{\"first_names\":\"Manual\",\"last_names\":\"Admin\",\"email\":\"" + email
                + "\",\"password\":\"ValidPassphrase-123!\"}";
    }

    private static String slug() {
        return "o" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static String email() {
        return "org-admin-" + UUID.randomUUID() + "@utn.edu.ar";
    }
}
