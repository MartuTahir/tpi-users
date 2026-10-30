package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import com.fasterxml.jackson.databind.JsonNode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** Audit-event coverage of the whitelist admin actions (add/remove/resolve). */
class WhitelistServiceIT extends AbstractIntegrationTest {

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired WhitelistService whitelist;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired EmailWhitelistRepository whitelistRepo;
    @Autowired StaffInvitationRepository staffInvitationRepo;
    @MockitoBean BackofficeParameterClient backoffice;

    @BeforeEach
    void setDomainPolicy() {
        when(backoffice.fetchDomainParameter(TUP_ID))
                .thenReturn(Optional.of(new ParameterValue(List.of("frc.utn.edu.ar"), 1)));
    }

    private UUID adminId() {
        User u = User.createForOrganization(TUP_ID, "N", "A", "adm-" + UUID.randomUUID() + "@frc.utn.edu.ar",
                "$2a$12$h", Role.ADMIN, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(u)).getId();
    }

    private UUID professorId() {
        User u = User.createForOrganization(TUP_ID, "N", "A", "prof-" + UUID.randomUUID() + "@frc.utn.edu.ar",
                "$2a$12$h", Role.PROFESSOR, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(u)).getId();
    }

    private UUID gestorId() {
        User u = User.createForOrganization(TUP_ID, "N", "A", "gestor-" + UUID.randomUUID() + "@frc.utn.edu.ar",
                "$2a$12$h", Role.GESTOR, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(u)).getId();
    }

    private UUID organizationId(Set<String> domains) {
        Organization organization = Organization.create("org-" + UUID.randomUUID().toString().substring(0, 8),
                "Test organization");
        UUID organizationId = organizations.saveAndFlush(organization).getId();
        when(backoffice.fetchDomainParameter(organizationId))
                .thenReturn(Optional.of(new ParameterValue(domains.stream().sorted().toList(), 1)));
        return organizationId;
    }

    private UUID adminId(UUID organizationId, String domain) {
        User user = User.createForOrganization(organizationId, "N", "A",
                "adm-" + UUID.randomUUID() + "@" + domain, "$2a$12$h", Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(user)).getId();
    }

    private UUID professorId(UUID organizationId, String domain) {
        User user = User.createForOrganization(organizationId, "N", "A",
                "prof-" + UUID.randomUUID() + "@" + domain, "$2a$12$h", Role.PROFESSOR, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(user)).getId();
    }

    private static void assertAccessDenied(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus().value()).isEqualTo(403);
    }

    @Test
    void add_publishes_a_WHITELIST_ENTRY_ADDED_event() {
        UUID actor = adminId();

        UUID entryId = whitelist.add(actor, "added@frc.utn.edu.ar", "PROFESSOR");

        OutboxEvent event = findOutboxEvent(entryId, "WHITELIST_ENTRY_ADDED");
        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("identity.audit.events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("entry_id").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("email").asText()).isEqualTo("added@frc.utn.edu.ar");
        assertThat(payload.get("role").asText()).isEqualTo(Role.PROFESSOR.name());
        assertThat(payload.get("added_by").asText()).isEqualTo(actor.toString());
    }

    @Test
    void whitelist_and_staff_invitations_use_the_selected_organizations_domain_policy() {
        UUID tupAdmin = adminId();
        assertThatThrownBy(() -> whitelist.add(tupAdmin, "tup-foreign-" + UUID.randomUUID() + "@gmail.com",
                "PROFESSOR"))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED);

        UUID ubaId = organizationId(Set.of("uba.edu.ar"));
        UUID otherId = organizationId(Set.of("other.edu.ar"));
        UUID ubaAdmin = adminId(ubaId, "uba.edu.ar");
        UUID ubaProfessor = professorId(ubaId, "uba.edu.ar");
        UUID otherAdmin = adminId(otherId, "other.edu.ar");
        String otherAddress = "same-" + UUID.randomUUID() + "@other.edu.ar";

        assertThatThrownBy(() -> whitelist.add(ubaAdmin, otherAddress, "PROFESSOR"))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED);
        assertThatThrownBy(() -> whitelist.request(ubaProfessor, otherAddress, "Colleague invitation"))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType()).isEqualTo(ErrorTypes.EMAIL_NOT_WHITELISTED);

        UUID otherEntryId = whitelist.add(otherAdmin, otherAddress, "PROFESSOR");
        assertThat(whitelistRepo.findByIdAndDeletedAtIsNull(otherEntryId)).get()
                .extracting(EmailWhitelist::getOrganizationId).isEqualTo(otherId);

        UUID unrestrictedId = organizationId(Set.of());
        UUID unrestrictedAdmin = adminId(unrestrictedId, "admin.example");
        UUID unrestrictedEntryId = whitelist.add(unrestrictedAdmin,
                "unrestricted-" + UUID.randomUUID() + "@gmail.com", "PROFESSOR");
        assertThat(whitelistRepo.findByIdAndDeletedAtIsNull(unrestrictedEntryId)).isPresent();
    }

    @Test
    void add_queues_a_registration_invitation_for_the_whitelisted_email() {
        UUID actor = adminId();
        String email = "invited-" + UUID.randomUUID() + "@frc.utn.edu.ar";

        UUID entryId = whitelist.add(actor, email, "GESTOR");

        OutboxEvent event = findOutboxEvent(invitationId(entryId), "EMAIL_STAFF_INVITATION");
        assertThat(event.getAggregateType()).isEqualTo("whitelist");
        assertThat(event.getMessageKey()).isEqualTo(invitationId(entryId).toString());
        assertThat(event.getDestinationTopic()).isEqualTo("notifications.events");
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);

        JsonNode envelope = outboxEnvelope(event);
        assertThat(envelope.get("event_version").asInt()).isEqualTo(1);
        JsonNode payload = envelope.get("payload");
        assertThat(payload.get("to").asText()).isEqualTo(email);
        assertThat(payload.at("/variables/role").asText()).isEqualTo(Role.GESTOR.name());
        assertThat(payload.at("/variables/enlace").asText()).contains("/staff-invitation#");
    }

    @Test
    void invitation_is_queued_without_a_synchronous_notifications_dependency() {
        UUID actor = adminId();
        String email = "mail-down-" + UUID.randomUUID() + "@frc.utn.edu.ar";

        // This test context has no Notifications service or SMTP dependency.
        UUID entryId = whitelist.add(actor, email, "PROFESSOR");

        assertThat(whitelistRepo.findByIdAndDeletedAtIsNull(entryId))
                .get()
                .extracting(EmailWhitelist::getEmail)
                .isEqualTo(email);
        OutboxEvent invitation = findOutboxEvent(invitationId(entryId), "EMAIL_STAFF_INVITATION");
        assertThat(invitation.getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void approving_a_request_queues_the_registration_invitation() {
        UUID admin = adminId();
        UUID professor = professorId();
        String email = "approved-invitation-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID requestId = whitelist.request(professor, email, "Colleague invitation");

        whitelist.resolve(admin, requestId, true, null);

        EmailWhitelist entry = whitelistRepo.findAllByDeletedAtIsNull().stream()
                .filter(candidate -> candidate.getEmail().equals(email))
                .findFirst()
                .orElseThrow();
        OutboxEvent event = findOutboxEvent(invitationId(entry.getId()), "EMAIL_STAFF_INVITATION");
        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("to").asText()).isEqualTo(email);
        assertThat(payload.at("/variables/role").asText()).isEqualTo(Role.PROFESSOR.name());
    }

    @Test
    void active_account_is_not_invited_again() {
        UUID actor = adminId();
        String email = "already-active-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        User existing = User.createForOrganization(TUP_ID, "Already", "Active", email,
                "$2a$12$h", Role.PROFESSOR, "v1");
        existing.forceStatusForTest(AccountStatus.ACTIVE);
        withPack(repo.saveAndFlush(existing));

        assertThatThrownBy(() -> whitelist.add(actor, email, "PROFESSOR"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getType())
                .isEqualTo(ErrorTypes.ALREADY_REGISTERED);
        assertThat(whitelistRepo.findAllByDeletedAtIsNull())
                .extracting(EmailWhitelist::getEmail)
                .doesNotContain(email);
    }

    @Test
    void pending_account_is_whitelisted_with_a_staff_invitation() {
        UUID actor = adminId();
        String email = "already-pending-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        User existing = User.createForOrganization(TUP_ID, "Already", "Pending", email,
                "$2a$12$h", Role.PROFESSOR, "v1");
        assertThat(existing.getAccountStatus()).isEqualTo(AccountStatus.PENDING_EMAIL);
        withPack(repo.saveAndFlush(existing));

        UUID entryId = whitelist.add(actor, email, "PROFESSOR");

        assertThat(countOutboxEvents(invitationId(entryId), "EMAIL_STAFF_INVITATION")).isEqualTo(1);
        assertThat(countOutboxEvents(entryId, "WHITELIST_ENTRY_ADDED")).isEqualTo(1);
    }

    @Test
    void remove_publishes_a_WHITELIST_ENTRY_REMOVED_event() {
        UUID actor = adminId();
        UUID entryId = whitelist.add(actor, "removed@frc.utn.edu.ar", "PROFESSOR");

        whitelist.remove(actor, entryId);

        OutboxEvent event = findOutboxEvent(entryId, "WHITELIST_ENTRY_REMOVED");
        assertThat(event.getMessageKey()).isEqualTo(entryId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("identity.audit.events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("entry_id").asText()).isEqualTo(entryId.toString());
        assertThat(payload.get("removed_by").asText()).isEqualTo(actor.toString());
    }

    @Test
    void removing_an_already_removed_entry_does_not_republish_the_event() {
        UUID actor = adminId();
        UUID entryId = whitelist.add(actor, "double-removed@frc.utn.edu.ar", "PROFESSOR");

        whitelist.remove(actor, entryId);
        assertThatThrownBy(() -> whitelist.remove(actor, entryId))
                .isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(entryId, "WHITELIST_ENTRY_REMOVED")).isEqualTo(1);
    }

    @Test
    void resolve_publishes_a_WHITELIST_REQUEST_RESOLVED_event() {
        UUID admin = adminId();
        UUID professor = professorId();
        UUID requestId = whitelist.request(professor, "resolved@frc.utn.edu.ar", "reason");

        whitelist.resolve(admin, requestId, true, null);

        OutboxEvent event = findOutboxEvent(requestId, "WHITELIST_REQUEST_RESOLVED");
        assertThat(event.getMessageKey()).isEqualTo(requestId.toString());
        assertThat(event.getDestinationTopic()).isEqualTo("identity.audit.events");

        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("request_id").asText()).isEqualTo(requestId.toString());
        assertThat(payload.get("requested_email").asText()).isEqualTo("resolved@frc.utn.edu.ar");
        assertThat(payload.get("approved").asBoolean()).isTrue();
        assertThat(payload.get("resolved_by").asText()).isEqualTo(admin.toString());
    }

    // ---- Role re-validated INSIDE the service, not only via @PreAuthorize ----
    // (a GESTOR is allowed everywhere here, same as ADMIN; only PROFESSOR/STUDENT are not).

    @Test
    void a_GESTOR_is_allowed_where_an_ADMIN_is() {
        UUID gestor = gestorId();
        UUID entryId = whitelist.add(gestor, "gestor-allowed@frc.utn.edu.ar", "PROFESSOR");

        assertThat(whitelist.list(gestor, 0, 10).content()).extracting(e -> e.id())
                .contains(entryId.toString());
    }

    @Test
    void add_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID professor = professorId();
        assertAccessDenied(() -> whitelist.add(professor, "blocked@frc.utn.edu.ar", "PROFESSOR"));
    }

    @Test
    void remove_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID admin = adminId();
        UUID professor = professorId();
        UUID entryId = whitelist.add(admin, "removable@frc.utn.edu.ar", "PROFESSOR");

        assertAccessDenied(() -> whitelist.remove(professor, entryId));
    }

    @Test
    void resolve_rejects_a_caller_that_is_NOT_admin_or_manager() {
        UUID professor = professorId();
        UUID requestId = whitelist.request(professor, "resolve-blocked@frc.utn.edu.ar", "reason");

        assertAccessDenied(() -> whitelist.resolve(professor, requestId, true, null));
    }

    @Test
    void list_rejects_a_caller_that_is_NOT_admin_or_manager() {
        assertAccessDenied(() -> whitelist.list(professorId(), 0, 10));
    }

    @Test
    void listRequests_rejects_a_caller_that_is_NOT_admin_or_manager() {
        assertAccessDenied(() -> whitelist.listRequests(professorId()));
    }

    @Test
    void request_rejects_a_caller_that_is_NOT_a_professor() {
        assertAccessDenied(() -> whitelist.request(adminId(), "not-a-professor@frc.utn.edu.ar", "reason"));
    }

    @Test
    void add_rejects_an_email_that_already_has_the_same_role() {
        String email = account(Role.PROFESSOR);
        assertThatThrownBy(() -> whitelist.add(adminId(), email, "PROFESSOR"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getType())
                .isEqualTo(ErrorTypes.ALREADY_REGISTERED);
    }

    @Test
    void add_rejects_inviting_a_professor_as_gestor() {
        String email = account(Role.PROFESSOR);
        assertThatThrownBy(() -> whitelist.add(gestorId(), email, "GESTOR"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.ALREADY_REGISTERED_OTHER_ROLE);
                    assertThat(api.getExtras()).containsEntry("current_role", "PROFESSOR");
                });
    }

    @Test
    void request_rejects_an_email_that_already_belongs_to_a_professor() {
        String email = account(Role.PROFESSOR);
        assertThatThrownBy(() -> whitelist.request(professorId(), email, "colega"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getType())
                .isEqualTo(ErrorTypes.ALREADY_REGISTERED);
    }

    @Test
    void request_rejects_an_email_that_already_belongs_to_another_role() {
        String email = account(Role.GESTOR);
        assertThatThrownBy(() -> whitelist.request(professorId(), email, "colega"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getType()).isEqualTo(ErrorTypes.ALREADY_REGISTERED_OTHER_ROLE);
                    assertThat(api.getExtras()).containsEntry("current_role", "GESTOR");
                });
    }

    @Test
    void resolve_rejects_approving_a_request_once_the_account_exists() {
        UUID admin = adminId();
        UUID professor = professorId();
        String email = "late-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID requestId = whitelist.request(professor, email, "reason");
        account(email, Role.PROFESSOR);

        assertThatThrownBy(() -> whitelist.resolve(admin, requestId, true, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getType())
                .isEqualTo(ErrorTypes.ALREADY_REGISTERED);
    }

    private String account(Role role) {
        return account(role.name().toLowerCase(java.util.Locale.ROOT) + "-" + UUID.randomUUID() + "@frc.utn.edu.ar", role);
    }

    private String account(String email, Role role) {
        User existing = User.createForOrganization(TUP_ID, "Ana", "Paz", email, "$2a$12$h", role, "v1");
        existing.forceStatusForTest(AccountStatus.ACTIVE);
        withPack(repo.saveAndFlush(existing));
        return email;
    }

    private UUID invitationId(UUID whitelistEntryId) {
        return staffInvitationRepo.findFirstByWhitelistEntryIdAndStateIn(whitelistEntryId,
                        EnumSet.allOf(StaffInvitationState.class))
                .orElseThrow()
                .getId();
    }
}
